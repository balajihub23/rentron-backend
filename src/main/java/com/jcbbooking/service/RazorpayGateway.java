package com.jcbbooking.service;

import com.jcbbooking.model.BookingSetting;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import java.util.Map;

@Service
public class RazorpayGateway {
    private RestClient client(BookingSetting settings) {
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(4000);
        factory.setReadTimeout(8000);
        return RestClient.builder().baseUrl("https://api.razorpay.com/v1").requestFactory(factory)
                .defaultHeaders(h -> h.setBasicAuth(settings.getKeyId(), settings.getKeySecret())).build();
    }

    public String order(BookingSetting settings, long amount, String currency, Long bookingId) {
        var response = client(settings).post().uri("/orders")
                .body(Map.of("amount", amount, "currency", currency, "receipt", "rentron-" + bookingId))
                .retrieve().body(Map.class);
        if (response == null || !(response.get("id") instanceof String id) || !id.matches("order_[a-zA-Z0-9]+"))
            throw new IllegalStateException("Order unavailable");
        return id;
    }

    public boolean captured(BookingSetting settings, String payment, String order, long amount, String currency) {
        if (!payment.matches("pay_[a-zA-Z0-9]+")) return false;
        var response = client(settings).get().uri("/payments/{id}",payment).retrieve().body(Map.class);
        return response != null && order.equals(response.get("order_id")) && payment.equals(response.get("id"))
                && "captured".equals(response.get("status")) && currency.equals(response.get("currency"))
                && response.get("amount") instanceof Number n && n.longValue() == amount;
    }
}
