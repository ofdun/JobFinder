package com.ofdun.jobfinder.features.payments;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.payments")
public class PaymentSettings {
    private boolean enabled = false;
    private String baseUrl = "https://api.yookassa.ru/v3";
    private String shopId = "";
    private String secretKey = "";
    private String returnUrl = "http://localhost:8088/legacy/vacancies/";
    private String confirmationOrigin = "https://yoomoney.ru";
    private Duration timeout = Duration.ofSeconds(10);
    private String price = "199.00";
    private int days = 7;
    private String subscriptionPrice = "499.00";
    private int subscriptionDays = 30;
    private String subscriptionReturnUrl = "http://localhost:8088/legacy/me/subscription";
}
