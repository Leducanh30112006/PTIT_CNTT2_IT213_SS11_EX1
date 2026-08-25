package com.example.ptit_cntt2_it213_ss11_ex1.config;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Slf4j
@Configuration
public class OpenTelemetryConfig {

    @Value("${management.otlp.tracing.endpoint:http://localhost:3000/api/public/otel/v1/traces}")
    private String otlpEndpoint;

    @Value("${management.otlp.tracing.headers.Authorization:Basic cGstbGYtcmlra2VpcGF5LXB1YmxpYy1rZXk6c2stbGYtcmlra2VpcGF5LXNlY3JldC1rZXk=}")
    private String authHeader;

    @Value("${opentelemetry.tracing.batch-processor.max-queue-size:2048}")
    private int maxQueueSize;

    @Value("${opentelemetry.tracing.batch-processor.schedule-delay:5000ms}")
    private Duration scheduleDelay;

    @Value("${opentelemetry.tracing.batch-processor.max-export-batch-size:512}")
    private int maxExportBatchSize;

    @Value("${opentelemetry.tracing.batch-processor.export-timeout:30000ms}")
    private Duration exportTimeout;

    @Bean
    public OtlpHttpSpanExporter otlpHttpSpanExporter() {
        log.info("Khởi tạo OtlpHttpSpanExporter kết nối Langfuse OTLP endpoint: {}", otlpEndpoint);
        return OtlpHttpSpanExporter.builder()
                .setEndpoint(otlpEndpoint)
                .addHeader("Authorization", authHeader)
                .setTimeout(exportTimeout)
                .build();
    }

    @Bean
    public BatchSpanProcessor batchSpanProcessor(OtlpHttpSpanExporter spanExporter) {
        log.info("Cấu hình OpenTelemetry BatchSpanProcessor phòng thủ: maxQueueSize={}, scheduleDelay={}, maxExportBatchSize={}, exportTimeout={}",
                maxQueueSize, scheduleDelay, maxExportBatchSize, exportTimeout);
        return BatchSpanProcessor.builder(spanExporter)
                .setMaxQueueSize(maxQueueSize)
                .setScheduleDelay(scheduleDelay)
                .setMaxExportBatchSize(maxExportBatchSize)
                .setExporterTimeout(exportTimeout)
                .build();
    }

    @Bean
    public SdkTracerProvider sdkTracerProvider(BatchSpanProcessor batchSpanProcessor) {
        Resource serviceResource = Resource.getDefault().toBuilder()
                .put(AttributeKey.stringKey("service.name"), "rikkeipay-assistant")
                .put(AttributeKey.stringKey("service.version"), "1.0.0")
                .put(AttributeKey.stringKey("deployment.environment"), "production")
                .build();

        return SdkTracerProvider.builder()
                .addSpanProcessor(batchSpanProcessor)
                .setResource(serviceResource)
                .build();
    }

    @Bean
    public OpenTelemetry openTelemetry(SdkTracerProvider sdkTracerProvider) {
        OpenTelemetrySdk openTelemetrySdk = OpenTelemetrySdk.builder()
                .setTracerProvider(sdkTracerProvider)
                .build();

        log.info("OpenTelemetry SDK initialized successfully with Langfuse OTLP Exporter & Non-blocking BatchSpanProcessor.");
        return openTelemetrySdk;
    }

    @Bean
    public Tracer tracer(OpenTelemetry openTelemetry) {
        return openTelemetry.getTracer("com.rikkeipay.assistant", "1.0.0");
    }
}
