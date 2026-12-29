package com.velan.production.shared.audit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.ContentCachingRequestWrapper;

@Configuration
public class AuditWebConfig implements WebMvcConfigurer {

    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final int MAX_CACHE_BYTES = 16_384;

    private final HttpWriteAuditInterceptor writeAuditInterceptor;

    public AuditWebConfig(HttpWriteAuditInterceptor writeAuditInterceptor) {
        this.writeAuditInterceptor = writeAuditInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(writeAuditInterceptor).addPathPatterns("/api/**");
    }

    @Bean
    public FilterRegistrationBean<OncePerRequestFilter> jsonBodyCachingFilter() {
        FilterRegistrationBean<OncePerRequestFilter> reg = new FilterRegistrationBean<>();
        reg.setFilter(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    FilterChain filterChain) throws ServletException, IOException {
                String method = request.getMethod();
                String contentType = request.getContentType();
                boolean shouldWrap = method != null
                        && WRITE_METHODS.contains(method.toUpperCase(Locale.ROOT))
                        && request.getRequestURI() != null
                        && request.getRequestURI().startsWith("/api/")
                        && contentType != null
                        && contentType.toLowerCase(Locale.ROOT).contains("application/json");
                if (shouldWrap && !(request instanceof ContentCachingRequestWrapper)) {
                    filterChain.doFilter(new ContentCachingRequestWrapper(request, MAX_CACHE_BYTES), response);
                } else {
                    filterChain.doFilter(request, response);
                }
            }
        });
        reg.addUrlPatterns("/api/*");
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        return reg;
    }
}
