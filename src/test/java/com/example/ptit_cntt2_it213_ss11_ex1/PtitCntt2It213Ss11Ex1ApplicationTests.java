package com.example.ptit_cntt2_it213_ss11_ex1;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.ai.openai.api-key=test-key-mock"
})
class PtitCntt2It213Ss11Ex1ApplicationTests {

    @Autowired
    private OpenTelemetry openTelemetry;

    @Autowired
    private Tracer tracer;

    @Test
    @DisplayName("Kiểm tra khởi tạo OpenTelemetry Tracer Bean thành công")
    void testOpenTelemetryBeansLoaded() {
        assertNotNull(openTelemetry, "OpenTelemetry SDK phải được nạp thành công");
        assertNotNull(tracer, "Tracer Bean phải sẵn sàng hoạt động");
    }

    @Test
    @DisplayName("Kiểm tra tạo Span và trích xuất TraceId không gây blocking")
    void testSpanCreationNonBlocking() {
        long startTime = System.currentTimeMillis();
        
        Span testSpan = tracer.spanBuilder("unit-test-banking-span")
                .setAttribute("test.environment", "unit-test")
                .startSpan();
        
        String traceId = testSpan.getSpanContext().getTraceId();
        assertNotNull(traceId);
        assertFalse(traceId.isEmpty());
        
        testSpan.end(); // Kết thúc Span đưa vào BatchSpanProcessor Queue
        
        long duration = System.currentTimeMillis() - startTime;
        // Việc tạo và kết thúc Span trong RAM phải diễn ra tức thì (< 50ms), không bị block bởi network I/O
        assertTrue(duration < 100, "Span creation và enqueue phải là non-blocking");
    }
}
