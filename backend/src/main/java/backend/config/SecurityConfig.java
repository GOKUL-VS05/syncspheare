package backend.config;

import backend.security.JwtAuthenticationFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.http.HttpMethod;

@Configuration
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {

        http
                // Enable CORS
                .cors(cors -> {})

                .csrf(csrf -> {
                    CookieCsrfTokenRepository csrfTokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
                    csrf.csrfTokenRepository(csrfTokens)
                            .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                            // Native Android calls use an explicit bearer token and cannot be forged by a browser.
                            .ignoringRequestMatchers(
                                    (RequestMatcher) request -> request.getServletPath().startsWith("/api/auth/"),
                                    (RequestMatcher) request -> request.getServletPath().equals("/api/pairings/claim"),
                                    (RequestMatcher) request -> {
                                        String header = request.getHeader("Authorization");
                                        return header != null && header.startsWith("Bearer ");
                                    }
                            );
                })

                // Stateless JWT
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                // Return an API-friendly status when a protected request has no valid JWT.
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) ->
                                response.sendError(jakarta.servlet.http.HttpServletResponse.SC_UNAUTHORIZED,
                                        "Authentication is required")))

                // Authorization rules
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()

                        // Public authentication APIs
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers("/api/csrf").permitAll()
                        .requestMatchers("/api/pairings/claim").permitAll()
                        .requestMatchers("/api/pairings/devices/*/connect-from-android")
                        .hasAuthority("ROLE_PAIRED_DEVICE")
                        .requestMatchers("/api/pairings/connect/*/approve")
                        .hasAuthority("ROLE_PAIRED_DEVICE")
                        .requestMatchers("/api/pairings/desktops/*/disconnect")
                        .hasAuthority("ROLE_PAIRED_DEVICE")
                        .requestMatchers(HttpMethod.DELETE, "/api/pairings/devices/*")
                        .hasAuthority("ROLE_PAIRED_DEVICE")
                        .requestMatchers("/api/pairings/challenges/**")
                        .hasAuthority("ROLE_ACCOUNT_OWNER")
                        .requestMatchers("/api/pairings/devices/*/connect")
                        .hasAuthority("ROLE_ACCOUNT_OWNER")
                        .requestMatchers("/api/pairings/connect/pending")
                        .hasAuthority("ROLE_ACCOUNT_OWNER")
                        .requestMatchers("/api/pairings/connect/*/desktop-approve")
                        .hasAuthority("ROLE_ACCOUNT_OWNER")
                        .requestMatchers("/api/pairings/connect/*/cancel")
                        .hasAuthority("ROLE_ACCOUNT_OWNER")
                        .requestMatchers("/api/pairings/devices/*")
                        .hasAuthority("ROLE_ACCOUNT_OWNER")
                        .requestMatchers("/api/pairings/**").authenticated()

                        // WebSocket endpoints
                        .requestMatchers("/ws").permitAll()
                        .requestMatchers("/ws/**").permitAll()

                        // Protected APIs
                        .requestMatchers("/api/device/**").authenticated()
                        .requestMatchers("/actuator/health").permitAll()
                        .requestMatchers("/actuator/**").denyAll()

                        // Everything else
                        .anyRequest().authenticated()
                )

                .formLogin(form -> form.disable())
                .httpBasic(httpBasic -> httpBasic.disable())

                // JWT Filter
                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }
}
