package com.subflow.api;

import com.subflow.api.dto.ApiDtos.WebhookResponse;
import com.subflow.service.WebhookPayload;
import com.subflow.service.WebhookProcessResult;
import com.subflow.service.WebhookProcessStatus;
import com.subflow.service.WebhookProcessingService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.subflow.common.error.BusinessException;
import com.subflow.outbox.WebhookSigner;
import com.subflow.service.WebhookSignatureVerifier;
import jakarta.validation.Validator;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * PG 웹훅 수신 API.
 *
 * <p>{@code (pg_provider, event_id)} 유니크로 멱등하게 적재하고, 전액 환불/취소 웹훅이면
 * 결제 원장 취소 + 구독 자동 해지 + {@code subscription.canceled} Outbox 발행 + 감사 로그까지 한 번에 처리한다.
 *
 * <p>이미 처리된 이벤트는 200 으로 조용히 넘긴다(재전송 안전). 처리 실패만 500 으로 돌려 PG 재전송을 유도한다.
 */
@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    private final WebhookProcessingService webhookProcessingService;
    private final WebhookSignatureVerifier signatureVerifier;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public WebhookController(WebhookProcessingService webhookProcessingService,
                             WebhookSignatureVerifier signatureVerifier,
                             ObjectMapper objectMapper, Validator validator) {
        this.webhookProcessingService = webhookProcessingService;
        this.signatureVerifier = signatureVerifier;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    /**
     * PG 웹훅 수신. 서명은 <b>받은 원본 본문 그대로</b> 검증해야 하므로 본문을 문자열로 받고,
     * 서명이 맞은 뒤에 JSON 으로 해석한다(서명 전에는 본문을 신뢰하지 않는다).
     */
    @PostMapping("/{provider}")
    public ResponseEntity<WebhookResponse> receive(
            @PathVariable String provider,
            @RequestBody String rawBody,
            @RequestHeader(name = WebhookSigner.HEADER, required = false) String signature) {
        Instant now = Instant.now();
        signatureVerifier.verify(provider, signature, rawBody, now);
        WebhookPayload payload = parse(rawBody);

        WebhookProcessResult result = webhookProcessingService.handle(provider, payload, now);
        WebhookResponse body = new WebhookResponse(result.status().name(), result.provider(),
                result.eventId(), result.message(), result.subscriptionId());
        if (result.status() == WebhookProcessStatus.FAILED) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
        }
        return ResponseEntity.ok(body);
    }

    private WebhookPayload parse(String rawBody) {
        WebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, WebhookPayload.class);
        } catch (JsonProcessingException e) {
            throw BusinessException.badRequest("INVALID_WEBHOOK_PAYLOAD", "웹훅 본문을 해석할 수 없습니다.");
        }
        if (payload == null || !validator.validate(payload).isEmpty()) {
            throw BusinessException.badRequest("INVALID_WEBHOOK_PAYLOAD",
                    "웹훅 본문에 eventId·eventType 이 필요합니다.");
        }
        return payload;
    }
}
