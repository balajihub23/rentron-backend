package com.jcbbooking.websocket;

import com.jcbbooking.security.CustomUserDetailsService;
import com.jcbbooking.security.jwt.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.List;

@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE + 99)
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final JwtTokenProvider jwtTokenProvider;
    private final CustomUserDetailsService userDetailsService;
    private final org.springframework.context.ApplicationContext applicationContext;

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic", "/queue");
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Pure WebSocket endpoints for native browser WebSocket clients
        registry.addEndpoint("/ws-rentron")
                .setAllowedOriginPatterns("*");
        registry.addEndpoint("/ws-rentron/websocket")
                .setAllowedOriginPatterns("*");

        // SockJS endpoint for legacy fallback clients
        registry.addEndpoint("/ws-rentron-sockjs")
                .setAllowedOriginPatterns("*")
                .withSockJS();
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (accessor != null && StompCommand.CONNECT.equals(accessor.getCommand())) {
                    List<String> authHeaders = accessor.getNativeHeader("Authorization");
                    String token = null;
                    if (authHeaders != null && !authHeaders.isEmpty()) {
                        String header = authHeaders.get(0);
                        if (header.startsWith("Bearer ")) {
                            token = header.substring(7);
                        } else {
                            token = header;
                        }
                    }
                    if (token == null) {
                        List<String> tokenHeaders = accessor.getNativeHeader("token");
                        if (tokenHeaders != null && !tokenHeaders.isEmpty()) {
                            token = tokenHeaders.get(0);
                        }
                    }

                    if (token != null && jwtTokenProvider.validateToken(token)) {
                        try {
                            UserDetails userDetails = userDetailsService.loadSession(jwtTokenProvider.getVerifiedClaims(token));
                            UsernamePasswordAuthenticationToken auth =
                                    new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
                            accessor.setUser(auth);
                            log.debug("STOMP session authenticated");
                        } catch (Exception e) {
                            log.debug("STOMP session authentication failed");
                            return null;
                        }
                    } else {
                        log.debug("STOMP CONNECT without valid JWT token (anonymous session)");
                    }
                } else if (accessor != null && StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
                    String dest = accessor.getDestination();
                    if (dest == null) return null;
                    if ("/topic/drivers/status".equals(dest)) return message;
                    if (!(accessor.getUser() instanceof UsernamePasswordAuthenticationToken auth)
                            || !(auth.getPrincipal() instanceof com.jcbbooking.security.CustomUserDetails user)) return null;
                    if (dest.startsWith("/topic/admin/"))
                        return user.getUser().getRole() == com.jcbbooking.model.Role.ADMIN ? message : null;
                    for (String prefix : List.of("/topic/user-events/", "/topic/booking-offers/", "/topic/support-messages/")) {
                        if (dest.startsWith(prefix)) return dest.equals(prefix + user.getId()) ? message : null;
                    }
                    if (dest.startsWith("/topic/booking/")) {
                        long id;
                        try { id = Long.parseLong(dest.substring("/topic/booking/".length())); }
                        catch (NumberFormatException ex) { return null; }
                        var booking = applicationContext.getBean(com.jcbbooking.repository.BookingRepository.class)
                                .findById(id).orElse(null);
                        if (booking == null || !user.getId().equals(booking.getCustomerId())) return null;
                    } else if (dest.startsWith("/topic/") || dest.startsWith("/queue/")) return null;
                } else if (accessor != null && StompCommand.SEND.equals(accessor.getCommand())) {
                    String dest = accessor.getDestination();
                    if (accessor.getUser() == null || dest == null || !dest.startsWith("/app/")) return null;
                }
                return message;
            }
        });
    }
}
