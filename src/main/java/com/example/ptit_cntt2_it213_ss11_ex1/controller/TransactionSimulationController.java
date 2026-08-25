package com.example.ptit_cntt2_it213_ss11_ex1.controller;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/v1/transactions")
@RequiredArgsConstructor
public class TransactionSimulationController {

    private final Tracer tracer;

    @PostMapping("/simulate")
    public ResponseEntity<Map<String, Object>> simulateTransaction(
            @RequestParam(defaultValue = "USR_999") String userId,
            @RequestParam(defaultValue = "500000") Long amount,
            @RequestParam(defaultValue = "VCB") String bankCode
    ) {
        String transactionId = "TXN-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        log.info("Bắt đầu xử lý giao dịch tài chính ID: {} cho user: {}, số tiền: {} VND", transactionId, userId, amount);

        // Tạo Span giám sát OpenTelemetry cho giao dịch
        Span parentSpan = tracer.spanBuilder("banking.transaction.process")
                .setAttribute("banking.txn.id", transactionId)
                .setAttribute("banking.user.id", userId)
                .setAttribute("banking.amount", amount)
                .setAttribute("banking.destination_bank", bankCode)
                .startSpan();

        try (Scope scope = parentSpan.makeCurrent()) {
            // Bước 1: Giả lập kiểm tra số dư và hạn mức
            Span validationSpan = tracer.spanBuilder("banking.validation.balance_check").startSpan();
            try {
                log.info("[{}] Xác thực số dư tài khoản người dùng...", transactionId);
                Thread.sleep(50); // Giả lập độ trễ DB
                validationSpan.setAttribute("validation.result", "PASSED");
                validationSpan.setStatus(StatusCode.OK);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                validationSpan.setStatus(StatusCode.ERROR, "Thread interrupted");
            } finally {
                validationSpan.end();
            }

            // Bước 2: Thực thi chuyển khoản
            Span executionSpan = tracer.spanBuilder("banking.core.transfer_money").startSpan();
            try {
                log.info("[{}] Thực hiện bút toán sang ngân hàng đích: {}", transactionId, bankCode);
                Thread.sleep(80); // Giả lập gọi Core Banking
                executionSpan.setAttribute("core.status", "COMMITTED");
                executionSpan.setStatus(StatusCode.OK);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                executionSpan.setStatus(StatusCode.ERROR, "Execution failed");
            } finally {
                executionSpan.end();
            }

            parentSpan.setStatus(StatusCode.OK);
            log.info("Giao dịch {} hoàn tất thành công. TraceId: {}", transactionId, parentSpan.getSpanContext().getTraceId());

            Map<String, Object> response = new HashMap<>();
            response.put("status", "SUCCESS");
            response.put("transactionId", transactionId);
            response.put("userId", userId);
            response.put("amount", amount);
            response.put("bankCode", bankCode);
            response.put("traceId", parentSpan.getSpanContext().getTraceId());
            response.put("timestamp", Instant.now().toString());

            return ResponseEntity.ok(response);
        } catch (Exception e) {
            parentSpan.setStatus(StatusCode.ERROR, e.getMessage());
            parentSpan.recordException(e);
            throw e;
        } finally {
            // Span kết thúc và đưa vào BatchSpanProcessor Queue bất đồng bộ
            parentSpan.end();
        }
    }
}
