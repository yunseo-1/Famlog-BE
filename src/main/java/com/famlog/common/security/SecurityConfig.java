package com.famlog.common.security;

import java.time.Duration;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.famlog.admin.service.AdminProperties;
import com.famlog.admin.web.AdminTokenFilter;
import com.famlog.common.appversion.AppVersionFilter;
import com.famlog.common.appversion.AppVersions;
import com.famlog.common.error.ErrorResponseWriter;
import com.famlog.common.ratelimit.RateLimitFilter;
import com.famlog.common.ratelimit.RateLimitProperties;
import com.famlog.common.ratelimit.RateLimiter;
import com.famlog.common.web.TraceIdFilter;
import com.famlog.common.web.WebAppProperties;
import com.famlog.group.service.GroupAccessChecker;

/**
 * 보안 필터 체인 (사양서 9.2, 9.3, 9.6).
 * 순서: TraceIdFilter(서블릿) → JWT 인증 → 요청 제한 → 그룹 경로 인가 → 컨트롤러.
 * 요청 제한·그룹 인가 필터는 빈으로 등록하지 않는다 (서블릿 필터로 한 번 더 등록되는 것을 막는다).
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    /** 토큰 없이 부를 수 있는 경로. 그 밖은 모두 인증 필요 */
    static final String[] PUBLIC_PATHS = {
            "/error",
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/prometheus", // 관리 포트에만 있다 (앱 포트에서는 404)
            "/livez",
            "/readyz",
            "/v3/api-docs",
            "/v3/api-docs.yaml",
            "/v3/api-docs/**",
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/api/v1/app/config",
            "/admin",
            "/admin/",
            "/admin/**",
            "/account-deletion",
            "/account-deletion/**",
            // 초대 링크 안내 페이지·Android App Links 확인 파일 (S22-3)
            "/invite/*",
            "/.well-known/assetlinks.json",
            "/api/v1/auth/**",
            "/api/v1/app/config",
            // WebSocket 핸드셰이크. 인증은 STOMP CONNECT 프레임의 토큰으로 한다 (StompAuthInterceptor)
            "/ws",
    };

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder,
            FamlogAuthenticationEntryPoint authenticationEntryPoint, FamlogAccessDeniedHandler accessDeniedHandler,
            RateLimitProperties rateLimitProperties, RateLimiter rateLimiter, GroupAccessChecker groupAccessChecker,
            ErrorResponseWriter errorResponseWriter, AdminProperties adminProperties, AppVersions appVersions)
            throws Exception {
        RateLimitFilter rateLimitFilter = new RateLimitFilter(rateLimitProperties, rateLimiter, errorResponseWriter);
        GroupPathAccessFilter groupPathAccessFilter = new GroupPathAccessFilter(groupAccessChecker,
                errorResponseWriter);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.decoder(jwtDecoder))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterAfter(rateLimitFilter, BearerTokenAuthenticationFilter.class)
                .addFilterAfter(groupPathAccessFilter, RateLimitFilter.class)
                // 관리자 토큰(/admin/api), 강제 업데이트(426)는 사용자 인증 전에 본다
                .addFilterBefore(new AdminTokenFilter(adminProperties, errorResponseWriter),
                        BearerTokenAuthenticationFilter.class)
                .addFilterBefore(new AppVersionFilter(appVersions, errorResponseWriter),
                        BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    /**
     * 브라우저 출처 허용 (S22-3 웹 앱). famlog.web.allowed-origins 에 있는 출처만, 쿠키 없이(토큰은 Authorization 헤더).
     * 목록에 없는 출처의 사전 요청(preflight)은 403. Android 앱은 Origin 을 보내지 않아 영향이 없다
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource(WebAppProperties webAppProperties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(webAppProperties.allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        cors.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE,
                AppVersionFilter.PLATFORM_HEADER, AppVersionFilter.VERSION_HEADER));
        cors.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER, TraceIdFilter.HEADER));
        cors.setAllowCredentials(false);
        cors.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }
}
