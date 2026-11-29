#!/bin/sh
# 서버를 AWS Systems Manager 에 하이브리드 노드로 등록한다 (S22-1b, Lightsail 은 인스턴스 역할이 없다).
# 등록하면 GitHub Actions 가 SSH 없이 SSM Run Command 로 deploy.sh 를 부를 수 있다 (docs/runbooks/deploy.md 2.6).
# 사용: sudo sh infra/prod/scripts/register-ssm.sh   → 하이브리드 활성화의 ID·코드를 묻는다 (코드는 화면에 보이지 않는다)
# 등록 뒤 콘솔 Fleet Manager 에서 이 노드(mi-...)에 태그 famlog-role=prod 를 붙인다 (배포가 이 태그로 서버를 찾는다).
set -eu
[ "$(id -u)" = 0 ] || { echo "root 로 실행하세요 (sudo)" >&2; exit 1; }
REGION=${AWS_REGION:-ap-northeast-2}
AGENT=/snap/amazon-ssm-agent/current/amazon-ssm-agent

snap list amazon-ssm-agent > /dev/null 2>&1 || snap install amazon-ssm-agent --classic

printf '활성화 ID: '
read -r ACTIVATION_ID
printf '활성화 코드: '
stty -echo
read -r ACTIVATION_CODE
stty echo
echo
[ -n "$ACTIVATION_ID" ] && [ -n "$ACTIVATION_CODE" ] || { echo "ID·코드가 비었습니다" >&2; exit 1; }

snap stop amazon-ssm-agent
"$AGENT" -register -id "$ACTIVATION_ID" -code "$ACTIVATION_CODE" -region "$REGION" -y > /dev/null
snap start amazon-ssm-agent

NODE_ID=$(grep -o '"ManagedInstanceID":"[^"]*"' /var/lib/amazon/ssm/registration 2>/dev/null | cut -d'"' -f4 || true)
echo "등록 완료: ${NODE_ID:-콘솔 Fleet Manager 에서 mi-... 확인} (태그 famlog-role=prod 를 붙이세요)"
