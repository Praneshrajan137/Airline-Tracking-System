package com.airlinetracker.flightdata.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/** Edge security boundary: allows guest flight/evidence routes, closes auth and unlisted endpoints. */
@Configuration
@EnableWebSecurity
public class EdgeSecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/prometheus").access((authentication, ctx) -> {
                            String remote = ctx.getRequest().getRemoteAddr();
                            boolean internal = isInternalOrLoopback(remote)
                                    && ctx.getRequest().getHeader("X-Forwarded-For") == null;
                            return new AuthorizationDecision(internal);
                        })
                        .requestMatchers("/api/v1/auth/**").denyAll()
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/flight/*",
                                "/api/v1/flight/*/candidates",
                                "/api/v1/flight/*/instance/*",
                                "/api/v1/flight/*/summary",
                                "/api/v1/flight/*/summary/*",
                                "/api/v1/flight/*/evidence/*",
                                "/api/v1/flight/*/evidence/*/history",
                                "/api/v1/flight/*/evidence/*/stream",
                                "/api/v1/provenance/public-key").permitAll()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/flight/*/instance/*/summary/retry",
                                "/api/v1/audit/direct",
                                "/api/v1/corroborate",
                                "/api/v1/provenance/verify").permitAll()
                        .anyRequest().denyAll()
                )
                .build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of(
                "http://localhost",
                "http://127.0.0.1",
                "http://localhost:3000",
                "http://localhost:5173"));
        config.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
        // Server-to-server B2B callers supply X-FlightTruth-B2B-Key; browsers use guest endpoints.
        config.setAllowedHeaders(List.of("Content-Type"));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    private static boolean isInternalOrLoopback(String addr) {
        if (addr == null || addr.isBlank()) return false;
        if ("127.0.0.1".equals(addr) || "::1".equals(addr) || "0:0:0:0:0:0:0:1".equals(addr)) return true;
        if (addr.startsWith("10.") || addr.startsWith("192.168.")) return true;
        if (addr.startsWith("172.")) {
            String[] parts = addr.split("\\.");
            if (parts.length >= 2) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
        }
        return false;
    }

    /** Prevent Spring Boot from generating and logging a default password. */
    @Bean
    public UserDetailsService noAccountUsers() {
        return username -> {
            throw new UsernameNotFoundException("Account access is disabled");
        };
    }
}
