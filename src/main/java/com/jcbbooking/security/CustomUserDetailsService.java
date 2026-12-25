package com.jcbbooking.security;

import com.jcbbooking.model.User;
import com.jcbbooking.repository.UserRepository;
import com.jcbbooking.service.MenuService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;
    private final MenuService menuService;

    @Transactional(readOnly = true)
    public UserDetails loadSession(io.jsonwebtoken.Claims claims) {
        Long id = claims.get("userId", Long.class);
        User user = id == null ? null : userRepository.findById(id).orElse(null);
        if (user == null || !Boolean.TRUE.equals(user.getActive())
                || !samePhone(user.getPhone(), claims.getSubject())
                || !user.getRole().name().equals(claims.get("role"))) {
            throw new UsernameNotFoundException("Session no longer matches an active account");
        }
        return new CustomUserDetails(user, menuService.getPermissionsForRole(user.getRole()));
    }

    private static boolean samePhone(String stored, String subject) {
        if (stored == null || stored.isBlank() || subject == null) return false;
        if (stored.equals(subject)) return true;
        return stored.replaceFirst("^[+]91(?=[0-9]{10}$)", "")
                .equals(subject.replaceFirst("^[+]91(?=[0-9]{10}$)", ""));
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User user;
        if (username.contains("@")) {
            user = userRepository.findByEmail(username)
                    .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + username));
        } else {
            user = userRepository.findByPhone(username)
                    .orElseThrow(() -> new UsernameNotFoundException("User not found with phone: " + username));
        }

        List<String> permissions = menuService.getPermissionsForRole(user.getRole());
        return new CustomUserDetails(user, permissions);
    }
}
