package com.businessflow.auth.util;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;

    public JwtAuthenticationFilter(JwtService jwtService, UserDetailsService userDetailsService) {
        this.jwtService = jwtService;
        this.userDetailsService = userDetailsService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        String token = getJwtFromRequest(request);

        if (token != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            JwtService.Identity identity;
            try {
                identity = jwtService.verify(token);
            } catch (RuntimeException ex) {
                identity = null;
            }
            if (identity != null) {
                try {
                    var userDetails = userDetailsService.loadUserByUsername(identity.username());
                    Set<String> currentRoles = userDetails.getAuthorities().stream()
                            .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                            .collect(Collectors.toSet());
                    // Do not report a different identity/role set for /me than
                    // the one carried by the signed token. Require fresh login.
                    if (userDetails.isEnabled() && userDetails.isAccountNonExpired()
                            && userDetails.isAccountNonLocked() && userDetails.isCredentialsNonExpired()
                            && currentRoles.equals(Set.copyOf(identity.roles()))) {
                        var authentication = new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
                        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    }
                } catch (UsernameNotFoundException ex) {
                    // Deleted/renamed account is no longer authenticated, not a 500.
                }
            }
        }

        filterChain.doFilter(request, response);
    }

    private String getJwtFromRequest(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}
