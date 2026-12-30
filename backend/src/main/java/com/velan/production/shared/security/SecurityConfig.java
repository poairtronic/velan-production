package com.velan.production.shared.security;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.config.AppProperties;
import com.velan.production.shared.error.CorrelationIdFilter;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ErrorResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    public static final String[] PUBLIC_PATHS = {
            "/actuator/health/**",
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
            "/api/v1/auth/logout",
            // Authenticated inside NotificationSseController via single-use short-TTL ticket
            "/api/v1/notifications/stream"
    };

    public static final String[] LOCAL_OPENAPI_PATHS = {
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html"
    };

    @Bean
    public PasswordEncoder passwordEncoder(SecurityProperties properties) {
        return new BCryptPasswordEncoder(properties.password().bcryptStrength());
    }

    @Bean
    public JwtDecoder jwtDecoder(JwtService jwtService) {
        return jwtService::validateAccessToken;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            PermissionRepository permissionRepository,
            ObjectMapper objectMapper,
            AppProperties appProperties,
            SecurityProperties securityProperties,
            ObjectProvider<Clock> utcClockProvider,
            Environment environment,
            AuditService auditService) throws Exception {

        boolean isLocal = environment.acceptsProfiles(Profiles.of("local"));
        LoginRateLimitFilter loginRateLimitFilter = new LoginRateLimitFilter(securityProperties, objectMapper,
                utcClockProvider);
        PasswordChangeGateFilter passwordChangeGateFilter = new PasswordChangeGateFilter(objectMapper,
                utcClockProvider);

        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource(appProperties)))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(loginRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(passwordChangeGateFilter, BearerTokenAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(PUBLIC_PATHS).permitAll();
                    if (isLocal) {
                        auth.requestMatchers(LOCAL_OPENAPI_PATHS).permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter(permissionRepository)))
                        .authenticationEntryPoint(authenticationEntryPoint(objectMapper)))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authenticationEntryPoint(objectMapper))
                        .accessDeniedHandler(accessDeniedHandler(objectMapper, auditService)));

        return http.build();
    }

    private Converter<Jwt, AbstractAuthenticationToken> jwtAuthenticationConverter(
            PermissionRepository permissionRepository) {
        return jwt -> {
            UUID userId = UUID.fromString(jwt.getSubject());
            if (!permissionRepository.isUserActive(userId)) {
                throw new InsufficientAuthenticationException("User account is inactive or missing");
            }
            Optional<Instant> passwordChangedAt = permissionRepository.passwordChangedAt(userId);
            if (passwordChangedAt.isPresent()) {
                Instant issuedAt = jwt.getIssuedAt();
                Instant changedSeconds = passwordChangedAt.get().truncatedTo(ChronoUnit.SECONDS);
                if (issuedAt == null || issuedAt.truncatedTo(ChronoUnit.SECONDS).isBefore(changedSeconds)) {
                    throw new InsufficientAuthenticationException("Token issued before password change");
                }
            }
            String employeeCode = jwt.getClaimAsString(JwtService.CLAIM_EMPLOYEE_CODE);
            List<String> roles = jwt.getClaimAsStringList(JwtService.CLAIM_ROLES);
            if (roles == null) {
                roles = List.of();
            }
            List<SimpleGrantedAuthority> authorities = roles.stream()
                    .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                    .toList();
            boolean mustChangePassword = permissionRepository.mustChangePassword(userId);
            AuthenticatedUser principal = new AuthenticatedUser(userId, employeeCode, roles, mustChangePassword);
            return new UsernamePasswordAuthenticationToken(principal, jwt, authorities);
        };
    }

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint(ObjectMapper objectMapper) {
        return (request, response, authException) -> writeError(response, objectMapper, HttpStatus.UNAUTHORIZED,
                ErrorCode.ERR_UNAUTHORIZED, "Authentication required");
    }

    @Bean
    public AccessDeniedHandler accessDeniedHandler(ObjectMapper objectMapper, AuditService auditService) {
        return (request, response, accessDeniedException) -> {
            auditService.recordIndependent(AuditEvent.of(
                    AuditAction.ACCESS_DENIED,
                    "ENDPOINT",
                    request.getRequestURI(),
                    null,
                    null,
                    java.util.Map.of("method", request.getMethod(), "path", request.getRequestURI()),
                    null));
            writeError(response, objectMapper, HttpStatus.FORBIDDEN, ErrorCode.ERR_FORBIDDEN, "Access denied");
        };
    }

    private static void writeError(
            HttpServletResponse response,
            ObjectMapper objectMapper,
            HttpStatus status,
            ErrorCode code,
            String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ErrorResponse body = new ErrorResponse(
                status.value(),
                code.name(),
                message,
                List.of(),
                MDC.get(CorrelationIdFilter.MDC_KEY),
                Instant.now());
        objectMapper.writeValue(response.getWriter(), body);
    }

    private static CorsConfigurationSource corsConfigurationSource(AppProperties appProperties) {
        CorsConfiguration config = new CorsConfiguration();
        List<String> origins = appProperties.cors().allowedOrigins().stream()
                .filter(o -> o != null && !o.isBlank())
                .toList();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Correlation-Id", "Idempotency-Key"));
        config.setExposedHeaders(List.of("X-Correlation-Id"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
