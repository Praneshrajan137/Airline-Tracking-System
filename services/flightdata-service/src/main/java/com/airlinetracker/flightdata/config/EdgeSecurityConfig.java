package com.airlinetracker.flightdata.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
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
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/prometheus").permitAll()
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
        config.setAllowedHeaders(List.of("Content-Type"));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /** Prevent Spring Boot from generating and logging a default password. */
    @Bean
    public UserDetailsService noAccountUsers() {
        return username -> {
            throw new UsernameNotFoundException("Account access is disabled");
        };
    }
}
