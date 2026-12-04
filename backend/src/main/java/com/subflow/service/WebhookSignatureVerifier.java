package com.subflow.service;

import com.subflow.common.error.BusinessException;
import com.subflow.config.SubFlowProperties;
import com.subflow.outbox.WebhookSigner;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 들어오는 PG 웹훅의 HMAC-SHA256 서명 검증.
 *
 * <p>헤더 {@code X-SubFlow-Signature: t=<epochSeconds>,v1=<hex>} 에서 {@code v1} 은
 * {@code HMAC_SHA256(secret, t + "." + 원본 본문)} 이다(나가는 웹훅과 같은 형식).
 * 본문이 바뀌거나, 서명 시각이 허용 오차를 벗어나면(재전송 방지) 거부한다.
 * 시크릿은 provider 별 설정({@code subflow.webhook.secrets.<provider>})에서 읽고, 없는 provider 는 거부한다(fail closed).
 * 실패 사유는 응답에 자세히 알리지 않고(401 하나), 서버 로그에만 provider 와 사유 분류를 남긴다. 시크릿·서명 값은 남기지 않는다.
 */
@Component
public class WebhookSignatureVerifier {

    public static final String ERROR_CODE = "INVALID_WEBHOOK_SIGNATURE";

    private static final Logger log = LoggerFactory.getLogger(WebhookSignatureVerifier.class);

    private final SubFlowProperties properties;

    public WebhookSignatureVerifier(SubFlowProperties properties) {
        this.properties = properties;
    }

    /** 서명이 올바르지 않으면 401 {@link #ERROR_CODE}. 검증을 끈 설정(로컬·테스트)에서는 통과한다. */
    public void verify(String provider, String signatureHeader, String rawBody, Instant now) {
        SubFlowProperties.Webhook config = properties.webhook();
        if (!config.verifySignature()) {
            return;
        }
        Optional<String> secret = config.secretFor(provider);
        if (secret.isEmpty()) {
            log.warn("웹훅 거부: provider={} 의 시크릿이 설정되지 않았습니다.", sanitize(provider));
            throw unauthorized();
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            log.warn("웹훅 거부: provider={} 서명 헤더가 없습니다.", sanitize(provider));
            throw unauthorized();
        }
        if (!WebhookSigner.verify(secret.get(), signatureHeader, rawBody, now, config.timestampTolerance())) {
            log.warn("웹훅 거부: provider={} 서명이 맞지 않거나 시각이 허용 오차를 벗어났습니다.", sanitize(provider));
            throw unauthorized();
        }
    }

    private static BusinessException unauthorized() {
        return new BusinessException(ERROR_CODE, "웹훅 서명을 확인할 수 없습니다.", HttpStatus.UNAUTHORIZED);
    }

    /** 로그 주입(개행 등)을 막기 위해 provider 문자열을 정리한다. */
    private static String sanitize(String value) {
        return value == null ? "null" : value.replaceAll("[^A-Za-z0-9_.-]", "_");
    }
}
