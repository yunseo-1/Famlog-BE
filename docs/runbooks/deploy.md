# 운영 배포 runbook (S22-1)

> 사양서 13장(MVP: VM 1대 + Docker Compose + S3), 9.4(TLS·비밀 관리), 12장(관측·백업), 16.3(운영 준비).
> 파일: `infra/prod/` (Compose·Nginx·스크립트·AWS 정책), `.github/workflows/deploy.yml`.
> 백업·복구는 [backup.md](backup.md), 사고 대응은 [incident.md](incident.md).

## 1. 구성

```
앱 ──HTTPS──▶ Nginx(80·443, Let's Encrypt) ──▶ API(:8080) ──▶ Postgres · Redis (컨테이너, 외부 비공개)
                                               │                └▶ 워커(사진 처리·AI 분석)
                                               └▶ S3 (파일, 서버 전용 IAM 사용자 키로 접근)
Prometheus · Alertmanager(→ Discord) · node-exporter: 서버 안에서만 (SSH 터널로 본다)
```

| 항목 | 값 |
|---|---|
| 이용 범위 | **가족 전용** (2026-11-29 결정: Play 출시는 보류, 써 보고 괜찮으면 출시). 앱은 Firebase App Distribution 으로 배포 |
| 서버 | AWS 서울 **Lightsail 4GB** 플랜(2vCPU·4GB·SSD 80GB·전송 4TB 포함, 월 $24), Ubuntu 24.04 LTS, 스왑 2GB, 고정 IP |
| 도메인 | `famlog.kr` (앱 API `https://api.famlog.kr`, 계정 삭제 안내·초대 링크 `https://famlog.kr`) |
| 열린 포트 | 80·443. SSH(22)는 **Lightsail 브라우저 SSH 에서만** (콘솔 로그인한 사람만) |
| 비밀 | 서버 `/opt/famlog/.env`(600), `/opt/famlog/secrets/`(700). 운영 키는 서버에서 새로 만든다 |
| S3 접근 | 서버 전용 IAM 사용자 `famlog-server` 의 접근 키 (두 버킷만). Lightsail 은 인스턴스 역할이 없다 |
| 배포 | main 머지 → 테스트 통과 → 이미지(GHCR) → **사용자 승인** → SSM Run Command(하이브리드 노드)로 `deploy.sh` |
| 알림 | 서버 장애: Alertmanager → Discord. 비용: AWS Budgets 80% → 이메일 |
| 백업 | 매일 03:00 KST + 배포 직전. 서버 7일 + 백업 버킷 30일 |

서버 폴더:

```
/opt/famlog/
├ app/          저장소 (배포한 커밋으로 맞춰 둔다. 직접 고치지 않는다)
├ .env          운영 비밀 (infra/prod/.env.example 형식)
├ secrets/      firebase-adminsdk.json, discord-webhook-url
└ backups/      암호화된 DB 백업 (7일)
```

## 2. 처음 한 번: AWS·GitHub 준비

리전은 모두 **서울(ap-northeast-2)**. `ACCOUNT_ID`(AWS 계정 번호 12자리), 버킷 이름은 실제 값으로 바꾼다.

### 2.1 도메인

1. `famlog.kr` 구매 (가비아 등 .kr 등록 대행). 자동 연장을 켠다.
2. 서버 고정 IP 를 받은 뒤(2.4) DNS 에 A 레코드 두 개: `famlog.kr`, `api.famlog.kr` → 고정 IP.
3. 웹 앱(아이폰 가족용, S22-3)은 GitHub Pages 가 서비스한다: CNAME `app.famlog.kr` → `<GitHub 계정>.github.io` (Famlog-Web 저장소 설정 > Pages 에서 사용자 도메인 `app.famlog.kr`, HTTPS 강제).

### 2.2 S3 버킷 두 개

| 버킷 | 용도 | 설정 |
|---|---|---|
| `famlog-media-<임의 문자>` | 사진·동영상 | 퍼블릭 액세스 차단·기본 암호화(SSE-S3)·버전 관리 끔 (모두 기본값) |
| `famlog-backup-<임의 문자>` | DB 백업 사본 | 위와 같음 + 수명 주기 규칙: 접두사 `db/`, 현재 버전 30일 뒤 만료 (`infra/prod/aws/backup-bucket-lifecycle.json` 과 같은 내용) |

앱은 Presigned URL 로 S3 에 직접 올리고 받는다. Android 앱은 CORS 가 필요 없지만 **웹 앱(브라우저)은 필요하다**:
미디어 버킷 > 권한(Permissions) > CORS(Cross-origin resource sharing) > 편집 → `infra/prod/aws/media-bucket-cors.json` 내용을 붙여 넣는다
(`https://app.famlog.kr` 에서 GET·PUT·HEAD 만). 백업 버킷에는 넣지 않는다.

### 2.3 서버 전용 IAM 사용자 (S3 접근 키)

1. IAM > 사용자 생성 `famlog-server` (콘솔 접근 없음).
2. 인라인 정책: `infra/prod/aws/server-s3-policy.json` 에서 `MEDIA_BUCKET`·`BACKUP_BUCKET` 을 실제 이름으로 바꿔 붙인다.
3. 보안 자격 증명 > 액세스 키 만들기 (사용 사례: AWS 외부에서 실행되는 애플리케이션). 3.3 에서 서버 `.env` 에만 넣는다 (저장소·채팅에 붙이지 않는다).

### 2.4 Lightsail 서버

1. Lightsail > 인스턴스 생성: 서울, Linux/Unix, **OS 전용 Ubuntu 24.04 LTS**, 플랜 **4GB($24)**, 이름 `famlog-prod`.
2. 네트워킹 > 고정 IP 생성 → `famlog-prod` 에 연결 (연결된 고정 IP 는 무료). 2.1 의 DNS 를 건다.
3. 네트워킹 > 방화벽 (IPv4 와 IPv6 모두):
   - HTTP 80, HTTPS 443: 모든 IP
   - SSH 22: **"Lightsail 브라우저 SSH/RDP 로 제한"** 체크
   - 그 밖의 규칙은 지운다

### 2.5 SSM 하이브리드 활성화 (배포 통로)

Lightsail 서버를 Systems Manager 에 직접 등록한다. Run Command 는 기본(standard) 티어에서 무료다
(하이브리드 노드의 Session Manager·포트 포워딩은 유료 advanced 티어라 쓰지 않는다 → 접속은 브라우저 SSH, 관리자 도구는 SSH 터널).

1. IAM > 역할 `famlog-ssm-hybrid`: 사용자 지정 신뢰 정책 `infra/prod/aws/ssm-hybrid-role-trust.json` (`ACCOUNT_ID` 바꾸기), 권한 `AmazonSSMManagedInstanceCore`.
2. Systems Manager > 하이브리드 활성화 > 활성화 생성: 인스턴스 제한 1, IAM 역할 `famlog-ssm-hybrid`, 만료 1~2일.
   **활성화 ID·코드는 한 번만 보인다** → 잠깐 메모해 두고 3.4 에서 쓴 뒤 지운다.

### 2.6 GitHub → AWS 배포 역할 (OIDC, 키 저장 없음)

1. IAM > 자격 증명 공급자 > OpenID Connect 추가: URL `https://token.actions.githubusercontent.com`, 대상 `sts.amazonaws.com`.
2. 역할 `famlog-github-deploy`: 신뢰 정책 `infra/prod/aws/deploy-role-trust.json`, 인라인 정책 `infra/prod/aws/deploy-role-policy.json` (둘 다 `ACCOUNT_ID` 바꾸기).
   이 역할은 `famlog-role=prod` 태그가 붙은 서버에 `AWS-RunShellScript` 만 보낼 수 있고, `production` 환경의 워크플로만 쓸 수 있다.
   신뢰 정책의 `sub` 는 `repo:yunseo-1@171217518/Famlog-BE@1454955071:environment:production` 이다.
   이 저장소는 OIDC 토큰에 소유자·저장소 숫자 ID 가 붙는 형식(`use_immutable_subject`)을 쓴다. `repo:yunseo-1/Famlog-BE:...` 로 쓰면
   `Not authorized to perform sts:AssumeRoleWithWebIdentity` 로 실패한다 (2026-12-08 첫 배포에서 확인).
3. GitHub 저장소 > Settings:
   - Environments > `production` → Required reviewers 에 본인, Deployment branches 는 `main` 만.
   - Secrets and variables > Actions > Variables: `AWS_DEPLOY_ROLE_ARN` = 위 역할 ARN.

### 2.7 비용 알림

AWS Budgets > 월 예산 $50 → 실제 비용 80% 에 이메일 알림. Claude API 는 Console 의 사용 한도와 앱 안 월 상한(7.2)이 따로 막는다.

### 2.8 Discord 웹훅

알림 받을 채널 > 채널 편집 > 연동 > 웹후크 만들기 → URL 복사 (3.3 에서 서버 파일로 넣는다. 저장소·채팅에 붙이지 않는다).

## 3. 처음 한 번: 서버 준비

### 3.1 서버 접속

Lightsail > 인스턴스 `famlog-prod` > **SSH 를 사용하여 연결** (브라우저 창, 사용자 `ubuntu`, 명령은 `sudo` 로).
붙여넣기는 창 오른쪽 아래 클립보드 아이콘에 넣은 뒤 마우스 오른쪽(또는 Ctrl+Shift+V).
브라우저 SSH 는 한글 출력이 깨지고 Ctrl 키(Ctrl+D·Ctrl+W 등)가 잘 먹지 않는다. 숫자·영문 결과로 확인하고, 입력은 아래처럼 Enter 로 끝나는 방식을 쓴다.

### 3.2 설치

```bash
curl -fsSL https://raw.githubusercontent.com/yunseo-1/Famlog-BE/main/infra/prod/scripts/setup-server.sh | sudo sh
```

Docker·Compose·AWS CLI, 스왑, `/opt/famlog`, cron(백업·인증서 갱신)을 준비하고 `init-env.sh` 로 비밀 파일을 만든다.
DB·Redis 비밀번호, JWT 키(`prod-YYYYMMDD`), 관리자 토큰, 백업 암호는 이때 무작위로 생긴다. 값은 출력하지 않는다.

### 3.3 비밀 채우기

`init-env.sh` 가 "직접 채울 항목" 이름을 알려 준다. **값을 화면에 출력하거나 채팅·저장소에 붙이지 않는다.**

```bash
sudo nano /opt/famlog/.env
```

| 항목 | 값 |
|---|---|
| `ACME_EMAIL` | 인증서 만료 안내 받을 이메일 |
| `S3_BUCKET_MEDIA` | 2.2 의 미디어 버킷 |
| `S3_ACCESS_KEY`·`S3_SECRET_KEY` | 2.3 의 접근 키 |
| `BACKUP_S3_URI` | `s3://famlog-backup-xxxx/db` |
| `KAKAO_APP_ID`·`GOOGLE_CLIENT_ID`·`KAKAO_REST_API_KEY` | 로컬과 같은 앱 값 (릴리스 키 해시·SHA-1 은 앱 쪽에서 콘솔에 추가, 아래 "앱 서명 지문 등록"). `GOOGLE_CLIENT_ID` 는 Firebase 프로젝트의 웹 클라이언트 ID (Android 앱과 웹 앱이 같이 쓴다). 클라이언트를 바꿀 때는 `새 ID,예전 ID` 로 잠시 둘 다 넣는다 |
| `KAKAO_CLIENT_SECRET` | 카카오 > 보안 > Client Secret 을 **켰을 때만**. 꺼져 있으면 비워 둔다 |
| `WEB_APP_URL` | 기본값 `https://app.famlog.kr` 그대로. 카카오 디벨로퍼스 > 카카오 로그인 > Redirect URI 에 `https://app.famlog.kr/auth/kakao` 를 등록한다 |
| `ANDROID_CERT_SHA256` | App Distribution 으로 나눠 주는 APK 서명 키의 SHA-256 지문 (`AA:BB:…`). 비우면 초대 링크가 앱 대신 웹 안내 페이지로 열린다 |
| `ANTHROPIC_API_KEY` | **운영용 키를 새로 만든다** (Console 에서 이름 `famlog-prod`, 사용 한도 설정) |

파일 두 개. 값이 화면에 보이지 않게 숨김 입력으로 받는다. 붙여넣기 → Enter 한 번:

```bash
# Discord 웹훅 URL: 웹훅 URL 을 클립보드 아이콘에 넣은 뒤 아래 줄 실행 → Paste into terminal → Enter
stty -echo; read -r V; stty echo; printf '%s\n' "$V" | sudo sh -c 'umask 077; cat > /opt/famlog/secrets/discord-webhook-url'; unset V
# Firebase 서비스 계정 키: 여러 줄 JSON 이라 내 Mac 에서 한 줄 base64 로 복사한다 → base64 -i ~/.famlog/firebase-adminsdk.json | tr -d '\n' | pbcopy
stty -echo; read -r V; stty echo; printf '%s' "$V" | base64 -d | sudo sh -c 'umask 077; cat > /opt/famlog/secrets/firebase-adminsdk.json'; unset V
# 온전한지 확인 (내용은 출력하지 않는다). 끝나면 Mac 클립보드 비우기 → pbcopy < /dev/null
sudo wc -c /opt/famlog/secrets/discord-webhook-url
sudo python3 -c 'import json,sys; json.load(open(sys.argv[1]))' /opt/famlog/secrets/firebase-adminsdk.json && echo OK
```

- `read` 를 실행한 뒤 붙여넣지 않고 Enter 를 누르면 빈 값이 들어간다. `wc -c` 가 0 에 가까우면 다시 한다.
- 두 파일은 600 그대로 두고 **주인을 컨테이너 사용자로 바꾼다** (`init-env.sh`·`deploy.sh` 가 자동으로 맞춘다).
  `firebase-adminsdk.json` → uid 10001 (api), `discord-webhook-url` → uid 65534 (alertmanager).
  root 소유로 두면 api 가 `AccessDeniedException: /run/secrets/firebase-adminsdk.json` 로 계속 재시작한다 (2026-12-08 첫 배포에서 확인).

.env 한 줄만 바꿀 때 (예: `GOOGLE_CLIENT_ID`): 값을 `read` 로 받아 `sed` 로 넣지 말고(빈 값이면 줄이 지워진다), 지우고 붙이는 한 줄로 한다.

```bash
sudo sed -i '/^GOOGLE_CLIENT_ID=/d' /opt/famlog/.env && echo 'GOOGLE_CLIENT_ID=<웹 ID>,<예전 ID>' | sudo tee -a /opt/famlog/.env >/dev/null
sudo grep '^GOOGLE_CLIENT_ID=' /opt/famlog/.env | awk -F'[=,]' '{print NF-1, length($0)}'   # ID 개수, 길이
```

바꾼 값은 다음 배포 때 api 가 다시 만들어지며 반영된다 (같은 SHA 로 다시 배포해도 된다).

다시 `sudo sh /opt/famlog/app/infra/prod/scripts/init-env.sh` 를 돌려 "모든 항목이 채워져 있습니다" 를 확인한다 (있는 값은 바꾸지 않는다).
**`BACKUP_PASSPHRASE` 를 비밀번호 관리자에도 보관한다** (`sudo grep ^BACKUP_PASSPHRASE= /opt/famlog/.env` 를 보는 즉시 옮기고 `clear`).

#### 앱 서명 지문 등록 (릴리스 APK 를 처음 나눠 주기 전)

릴리스 APK 는 업로드 키(`upload.jks`)로 서명한다. 이 키의 지문이 아래 네 곳에 모두 있어야 한다. 하나라도 빠지면 그 기능만 조용히 안 된다.

| 어디 | 무엇 | 빠지면 |
|---|---|---|
| Google Cloud > 사용자 인증 정보 > OAuth Android 클라이언트 | `com.famlog` + 업로드 키 SHA-1 | Google 로그인 실패 |
| Google Cloud > 사용자 인증 정보 > API 키 **"Android key (auto created by Firebase)"** > 애플리케이션 제한 | `com.famlog` + 업로드 키 SHA-1 (디버그 키 SHA-1 도) | **FCM 토큰을 못 받아 푸시가 안 온다.** 앱은 토큰 등록을 조용히 건너뛰어 서버 `device_tokens` 에 행이 없다 (2026-12-15 운영 확인에서 겪음) |
| 카카오 디벨로퍼스 > 플랫폼 > Android > 키 해시 | 업로드 키 키 해시 (base64) | 카카오 로그인 실패 |
| 운영 `.env` `ANDROID_CERT_SHA256` | 업로드 키 SHA-256 | 초대 링크가 앱 대신 웹 안내 페이지로 열린다 |

푸시가 안 올 때 서버 쪽 확인 (토큰 값은 출력하지 않는다):

```bash
cd /opt/famlog/app
sudo sh infra/prod/scripts/compose.sh exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT user_id, platform, length(fcm_token), updated_at FROM device_tokens ORDER BY 1"'
curl -s localhost:9090/api/v1/query --data-urlencode 'query=famlog_push_failures_total'   # 실패 이유별 횟수
```

행이 없으면 앱(위 API 키 제한), 행이 있는데 실패 횟수가 늘면 서버·FCM 쪽이다.

### 3.4 SSM 등록

```bash
sudo sh /opt/famlog/app/infra/prod/scripts/register-ssm.sh   # 2.5 의 활성화 ID·코드를 묻는다
```

1. Systems Manager > Fleet Manager 에 노드 `mi-...` 가 **온라인** 으로 보인다.
2. 그 노드 > 태그 > **`famlog-role` = `prod`** 추가 (배포가 이 태그로 서버를 찾는다). `Name` = `famlog-prod` 도 붙여 두면 찾기 쉽다.
3. 하이브리드 활성화는 지운다 (등록된 노드는 그대로).

### 3.5 첫 배포

1. GHCR 이미지 공개: GitHub > Packages 에서 `famlog-api`·`famlog-worker`·`famlog-postgres` 를 Public 으로 바꾼다 (공개 저장소의 코드로 만든 이미지라 비밀이 없다. 서버가 로그인 없이 받는다). 처음 승인 전에 바꾼다.
2. Actions > deploy > Run workflow (main 의 최신 커밋 SHA 전체) → 승인.
   처음에는 인증서가 없으므로 `deploy.sh` 가 임시(자체 서명) 인증서로 Nginx 를 띄운다.
3. DNS 가 서버를 가리키는지 확인한 뒤 서버에서 인증서를 발급한다:
   ```bash
   cd /opt/famlog/app
   sudo sh infra/prod/scripts/init-cert.sh --staging   # 시험 발급 (한도 없음)
   sudo sh infra/prod/scripts/init-cert.sh              # 실제 발급
   ```
4. 확인 (7장 체크리스트).
5. 앱에 운영 주소 전달: `API_BASE_URL=https://api.famlog.kr` (WebSocket 은 `wss://api.famlog.kr/ws`).

## 4. 평소 배포

1. PR 머지 → `backend-test` 통과 → `deploy` 가 이미지를 올리고 **승인 대기**.
2. Actions 에서 Review deployments → Approve.
3. 서버에서 `deploy.sh` 가: 설정 확인 → 이미지 받기 → **배포 전 DB 백업** → 교체(`up --wait`) → `/readyz` 확인.
4. 실패하면 워크플로가 빨간색이 되고 로그 마지막 줄에 되돌리기 명령이 나온다.
   - 이미지 받기·백업 단계에서 멈췄으면 지금 버전이 그대로 떠 있다.
   - 교체 중 멈췄으면 아래 5 의 되돌리기.

API 가 다시 뜨는 20~40초 동안 앱 요청이 실패할 수 있다 (MVP 는 서버 1대. 앱은 재시도·재연결한다). 사용자가 적은 시간에 승인한다.

## 5. 되돌리기

Actions > deploy > Run workflow 에 **이전 커밋 SHA**. 이전 이미지로 다시 띄운다 (Discord·Actions 로그에 이전 SHA 가 남는다).

DB 마이그레이션(Flyway)은 앞으로만 간다. 우리 마이그레이션은 칼럼·테이블을 더하는 방식이라 보통 이전 버전이 새 스키마에서도 뜬다.
이전 버전이 안 뜨면(칼럼 이름 변경·삭제가 있었던 경우) 배포 전 백업으로 복구한다: [backup.md](backup.md) "실제 복구".

## 6. 점검·운영 명령 (서버, 브라우저 SSH)

```bash
cd /opt/famlog/app
sudo sh infra/prod/scripts/compose.sh ps                    # 상태
sudo sh infra/prod/scripts/compose.sh logs --tail 200 api   # 로그 (본문·토큰은 남지 않는다)
curl -s localhost:8080/readyz                               # 준비 상태
tail -n 20 /var/log/famlog-backup.log                       # 백업 결과
```

관리자 도구·Prometheus·Alertmanager 는 밖에 열지 않는다. 필요할 때만 내 컴퓨터에서 SSH 터널로 본다:

1. Lightsail > 계정 > SSH 키 > 서울 기본 키 다운로드 → `~/.ssh/` 에 두고 `chmod 600`.
2. 방화벽 SSH 22 규칙에 잠깐 **내 IP** 를 추가한다 (`curl -s https://checkip.amazonaws.com`). "Lightsail 브라우저 SSH" 체크는 그대로 둔다.
3. 터널:
   ```bash
   # 관리자 도구 http://localhost:18080/admin (토큰은 서버 .env 의 FAMLOG_ADMIN_TOKEN), Prometheus :19090, Alertmanager :19093
   ssh -i ~/.ssh/LightsailDefaultKey-ap-northeast-2.pem -N \
     -L 18080:127.0.0.1:8080 -L 19090:127.0.0.1:9090 -L 19093:127.0.0.1:9093 ubuntu@<고정 IP>
   ```
4. 끝나면 터널을 Ctrl+C 로 닫고, SSH 규칙에서 내 IP 를 지워 "Lightsail browser SSH only" 로 되돌린다.

인증서: cron 이 하루 두 번 갱신을 확인한다 (`/var/log/famlog-cert.log`). 만료 30일 전부터 실제로 바뀐다.

## 7. 운영 시작 전 확인 (S22-1b 체크리스트)

- [ ] `https://api.famlog.kr/readyz` 200, `http://` 는 HTTPS 로 넘어간다
- [ ] `https://api.famlog.kr/admin`·`/actuator/health`·`/v3/api-docs` 는 404
- [ ] TLS 1.1 거절, HSTS 헤더 한 번 (`curl -sI`)
- [ ] 내 컴퓨터에서 22·5432·6379·8080·8091·9090 이 닫혀 있다 (22 는 브라우저 SSH 대역에만 열림)
- [ ] Fleet Manager 노드 온라인 + 태그 `famlog-role=prod`, 배포 워크플로 성공
- [ ] 앱(릴리스 빌드, App Distribution): 로그인 → 그룹 → 채팅(실시간) → 사진 → 푸시 (기기 2대·계정 2개, 받는 쪽 앱을 완전히 닫고 푸시 확인)
- [ ] 계정 삭제 안내 `https://famlog.kr/account-deletion` 열림 (출시 때 Play 등록용)
- [ ] 초대 안내 `https://famlog.kr/invite/ABCDEFGH` 열림(noindex), `/.well-known/assetlinks.json` 에 패키지·지문, Nginx 접속 기록에 `/invite/` 가 없다
- [ ] 웹 앱 `https://app.famlog.kr`: 카카오 로그인 → 채팅(실시간) → 사진 올리기(버킷 CORS) → 홈 화면 추가 뒤 웹 푸시
- [ ] Prometheus 대상 `famlog-api`·`node` 가 up, `famlog_worker_alive` 1, 디스크 지표에 `mountpoint="/"` 가 있다
- [ ] 첫 백업 뒤 `famlog_backup_last_success_timestamp_seconds` 가 보인다 (BackupStale 알림의 바탕)
- [ ] Discord 시험 알림 (워커를 멈추고 `compose.sh stop worker`, 알림이 오면 `start worker` → 해결됨 알림. 워커 신호 90초 + 규칙 3분 + 묶음 30초라 **5~6분** 걸린다)
- [ ] 백업 cron 결과와 백업 버킷에 사본, 복구 리허설 1회 ([backup.md](backup.md))
- [ ] 관리자 도구 SSH 터널 접속, 기능 플래그로 AI·위치 기능 끄기 확인 (사양서 16.3)
- [ ] AWS Budgets 알림 설정

## 8. 나중에 출시할 때

- 사용자가 늘면 EC2 `t3.medium` + 인스턴스 역할로 옮길 수 있다: `.env` 의 `S3_ACCESS_KEY`·`S3_SECRET_KEY` 를 비우고 `deploy.sh`·`init-env.sh` 의 필수 항목에서 빼면 AWS 기본 자격 증명(인스턴스 역할, IMDSv2 홉 제한 2)을 쓴다. 배포 역할 정책은 EC2·하이브리드 노드를 모두 허용한다.
- Play 출시 준비(정책 문서, 데이터 보안 양식, 위치기반서비스 신고)는 S22-2 로 그때 한다. Play 앱 서명을 쓰면 Play 서명 키 지문을 `ANDROID_CERT_SHA256` 에 쉼표로 더한다.
