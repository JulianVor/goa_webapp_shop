package de.goafestival.shop.config;

import de.goafestival.shop.service.ShopSettingsService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

/**
 * Protects this app's own small admin area (shop texts/legal pages/maintenance
 * toggle - NOT product management, that lives in the Medusa Admin Dashboard)
 * behind a single configurable login, same pattern as goa_webapp's SecurityConfig.
 * Everything else - the public storefront - stays open, unless an admin turns on
 * the whole-shop password gate from the settings panel (see {@link ShopLockFilter}),
 * which reuses this very same login.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(
            @Value("${app.admin.username:admin}") String username,
            @Value("${app.admin.password:admin}") String rawPassword,
            PasswordEncoder passwordEncoder) {
        return new InMemoryUserDetailsManager(
                User.withUsername(username)
                        .password(passwordEncoder.encode(rawPassword))
                        .roles("ADMIN")
                        .build());
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            @Value("${app.admin.username:admin}") String adminUsername,
            @Value("${app.admin.password:admin}") String adminPassword,
            ShopSettingsService shopSettingsService) throws Exception {
        http.addFilterBefore(new ShopLockFilter(adminUsername, adminPassword, shopSettingsService),
                UsernamePasswordAuthenticationFilter.class);
        http
                // Default (session-based) CSRF storage lazily calls request.getSession() the
                // moment Thymeleaf renders a form's hidden CSRF field - on a large page (e.g.
                // the Trikot detail page's many variants/options) that can happen only after
                // the response has already been auto-flushed/committed, which throws
                // IllegalStateException and aborts the render mid-page (purchase form, gallery
                // thumbnails and description all missing, but headers/status already sent as
                // 200 - see product-detail.html's purchase-form). A cookie-backed repository
                // needs no HttpSession, so it can't hit that; in the rare case the cookie
                // itself can't be (re)written because the response is already committed, that
                // write is just silently dropped instead of throwing.
                .csrf(csrf -> csrf.csrfTokenRepository(new CookieCsrfTokenRepository()))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .anyRequest().permitAll())
                .formLogin(form -> form
                        .loginPage("/login")
                        .defaultSuccessUrl("/admin", true)
                        .permitAll())
                .logout(logout -> logout
                        .logoutSuccessUrl("/")
                        .permitAll());
        return http.build();
    }
}
