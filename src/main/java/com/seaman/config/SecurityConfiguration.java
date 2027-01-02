package com.seaman.config;

import com.seaman.exception.CustomAuthenticationEntryPoint;
import com.seaman.filter.TokenFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import com.seaman.service.JwtTokenService;
import com.seaman.service.MessageCodeService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfiguration.class);

    private final JwtTokenService jwtTokenService;

    private final MessageCodeService messageCodeService;

    private final SecurityProperties securityProperties;

    private static final String[] PUBLIC_API = {
            "/v1/login",
            "/v1/register",
            "/v1/refresh-token",
            "/v1/activate-user/**",
            "/v1/reset-password",
            "/v1/activate-forgot-password",
            "/v1/profile/active",
            "/v1/payments/omise/webhook",

            // Master data
            "/v1/master",
            "/.well-known/assetlinks.json",
            "/.well-known/apple-app-site-association"
    };

    private static final String[] PUBLIC_DOCS = {
            "/swagger-ui.html",
            "/swagger-ui.html/**",
            "/swagger-ui/**",
            "/smart-seaman-swagger",
            "/smart-seaman-swagger/**",
            "/v3/api-docs/**"
    };

    private static final String[] PUBLIC_ACTUATOR = {
            "/actuator/**"
    };

    private static final String[] PUBLIC_HEALTH = {
            "/actuator/health",
            "/actuator/health/**"
    };

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {

        http.cors(config -> {
            CorsConfiguration cors = new CorsConfiguration();
            cors.setAllowCredentials(true);
            cors.setAllowedOriginPatterns(allowedOriginPatterns());
            cors.addAllowedHeader("*");
            cors.addAllowedMethod("GET");
            cors.addAllowedMethod("POST");
            cors.addAllowedMethod("PUT");
            cors.addAllowedMethod("DELETE");
            cors.addAllowedMethod("OPTIONS");

            UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
            source.registerCorsConfiguration("/**", cors);

            config.configurationSource(source);
        })
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.requestMatchers(publicPaths()).permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(authenticationEntryPoint()))
                .headers(headers -> headers
                        .frameOptions(frame -> frame.sameOrigin())
                        .addHeaderWriter(new StaticHeadersWriter("X-Content-Security-Policy", "script-src 'self'"))
                        .addHeaderWriter(new StaticHeadersWriter("Strict-Transport-Security",
                                "max-age=31536000 ; includeSubDomains")));
        http.addFilterBefore(new TokenFilter(jwtTokenService, messageCodeService),
                UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(8);
    }

    @Bean
    public AuthenticationEntryPoint authenticationEntryPoint() {
        return new CustomAuthenticationEntryPoint();
    }

    public static RequestRejectedHandler requestRejectedHandler() {
        return (request, response, requestRejectedException) -> {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            log.warn("Rejected request [{} {}]: {}", request.getMethod(), request.getRequestURI(),
                    sanitizeRequestRejectedMessage(requestRejectedException));
        };
    }

    @Bean
    public static BeanPostProcessor requestRejectedHandlerPostProcessor() {
        return new BeanPostProcessor() {
            private final RequestRejectedHandler requestRejectedHandler = requestRejectedHandler();

            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof FilterChainProxy) {
                    ((FilterChainProxy) bean).setRequestRejectedHandler(requestRejectedHandler);
                }
                return bean;
            }
        };
    }

    private static String sanitizeRequestRejectedMessage(RequestRejectedException ex) {
        return ex.getMessage().replaceAll("[\\r\\n]", " ");
    }

    private List<String> allowedOriginPatterns() {
        List<String> configured = securityProperties.getCors().getAllowedOriginPatterns();
        if (configured == null || configured.isEmpty()) {
            return Arrays.asList(
                    "https://mobile.smartseaman.com",
                    "https://admin.smartseaman.com"
            );
        }
        return configured;
    }

    private String[] publicPaths() {
        List<String> paths = new ArrayList<>(Arrays.asList(PUBLIC_API));
        if (securityProperties.getPublicPaths().isExposeActuator()) {
            paths.addAll(Arrays.asList(PUBLIC_ACTUATOR));
        } else {
            paths.addAll(Arrays.asList(PUBLIC_HEALTH));
        }
        if (securityProperties.getPublicPaths().isExposeDocs()) {
            paths.addAll(Arrays.asList(PUBLIC_DOCS));
        }
        return paths.toArray(new String[0]);
    }
}
