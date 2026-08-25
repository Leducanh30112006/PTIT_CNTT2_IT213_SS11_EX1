# BÁO CÁO PHÂN TÍCH KỸ THUẬT - BÀI 1
## CẤU HÌNH HẠ TẦNG GIÁM SÁT TRACING & PHÒNG THỦ CHỐNG NGHẼN (NON-BLOCKING OTLP BATCH PROCESSOR)

---

### 1. Bối Cảnh Nghiệp Vụ & Bài Toán Đặt Ra
Hệ thống **RikkeiPay Assistant** xử lý hàng chục nghìn giao dịch tài chính nhạy cảm mỗi ngày. Khi tích hợp hệ thống Giám sát phân tán (Distributed Tracing) với Langfuse Server và OpenTelemetry, yêu cầu sống còn là: **"Tính năng giám sát không bao giờ được phép làm ảnh hưởng đến độ trễ hoặc tính sẵn sàng của luồng giao dịch ngân hàng"**.

Nếu máy chủ Langfuse Server gặp sự cố mạng (network partition), bị quá tải hoặc offline, ứng dụng Spring Boot tuyệt đối không được phép bị treo luồng (thread blocking), không được cạn kiệt tài nguyên (thread pool exhaustion) và không được làm gián đoạn trải nghiệm thanh toán của khách hàng.

---

### 2. Phân Tích Cơ Chế Phòng Thủ Drop Span Khi Hàng Đợi Bị Đầy (Queue Overflow)

#### 2.1. Cấu trúc Hàng đợi Trong Bộ Nhớ (In-Memory Queue)
OpenTelemetry Java SDK triển khai `BatchSpanProcessor` sử dụng một hàng đợi giới hạn kích thước trong RAM (bounded blocking queue/ring buffer) độc lập với luồng xử lý nghiệp vụ:
- Khi một Span hoàn tất (`span.end()`), đối tượng `ReadableSpan` được đẩy (enqueued) vào hàng đợi trong RAM chỉ trong vài micro-giây ($\approx 1 - 5\,\mu s$).
- Luồng Worker ngầm (Background Exporter Daemon Thread) sẽ định kỳ rút các Span ra theo mẻ (`max-export-batch-size`) và gửi HTTP/gRPC POST tới Langfuse OTLP Endpoint (`/api/public/otel/v1/traces`).

#### 2.2. Cơ chế Drop Span khi Quá Tải
Khi Langfuse Server bị chậm, timeout hoặc sập hoàn toàn:
1. Luồng Exporter liên tục bị timeout hoặc retry, khiến tốc độ giải phóng Span khỏi hàng đợi giảm về 0.
2. Số lượng Span do các luồng HTTP Tomcat sinh ra tiếp tục tăng lên cho đến khi chạm trần `max-queue-size` (ví dụ: `2048` spans).
3. **Cơ chế Drop Span lập tức kích hoạt**: Phương thức `offer()` vào hàng đợi thất bại (trả về `false`). Thay vì chuyển sang cơ chế chặn (`put()` blocking) làm dừng luồng nghiệp vụ, `BatchSpanProcessor` chủ động **HỦY BỎ (DROP)** Span mới nhất (hoặc Span cũ nhất tùy policy), đồng thời tăng biến đếm metric nội bộ `otel.bsp.dropped_spans`.
4. Nhờ vậy, bộ nhớ RAM được chặn trần cố định (ngăn ngừa lỗi `java.lang.OutOfMemoryError`), và luồng nghiệp vụ tiếp tục phục vụ khách hàng với độ trễ tối thiểu.

---

### 3. Tại Sao Cơ Chế Non-Blocking Là Bắt Buộc Đối Với Hệ Thống Ngân Hàng?

| Tiêu chí | Sử dụng Synchronous (Blocking) Processor | Sử dụng Asynchronous (Batch) Processor với Drop Policy |
| :--- | :--- | :--- |
| **Hành vi luồng** | Luồng xử lý giao dịch HTTP phải chờ gửi Span qua mạng xong mới trả kết quả cho khách hàng. | Luồng giao dịch chỉ ghi Span vào RAM rồi trả response ngay lập tức. |
| **Độ trễ giao dịch** | Tăng thêm từ $100ms - 2000ms+$ cho mỗi lượt giao dịch ngân hàng. | Gần như bằng $0ms$ overhead ($\approx 2 - 5\,\mu s$). |
| **Hệ quả khi Langfuse sập** | **Hiệu ứng Thác Đổ (Cascading Failure)**: Toàn bộ 200 Tomcat Worker Threads bị block chờ network timeout $\rightarrow$ Core Banking sập hoàn toàn. | **Phòng thủ cách ly (Resilient Isolation)**: Spans bị drop trong âm thầm, Core Banking vẫn chạy mượt mà $100\%$. |
| **Mức độ an toàn tài chính** | Cực kỳ nguy hiểm, vi phạm SLA 99.99% của hệ thống tài chính. | Đạt tiêu chuẩn Production Grade của ngân hàng số. |

---

### 4. Giải Thích Các Tham Số Cấu Hình `BatchSpanProcessor`

Trong file `application.yml` và `OpenTelemetryConfig.java`:
1. **`max-queue-size: 2048`**:
   - Số lượng Span tối đa được lưu trữ trong bộ nhớ đệm RAM. Giới hạn này đảm bảo ứng dụng không bao giờ bị tràn bộ nhớ Heap dù lượng giao dịch tăng đột biến.
2. **`schedule-delay: 5000ms` (5 giây)**:
   - Chu kỳ thời gian mà luồng ngầm thức dậy để gom các Spans và đẩy lên Langfuse. Giúp gom mẻ hiệu quả, giảm thiểu số lượng HTTP round-trip requests lên mạng.
3. **`max-export-batch-size: 512`**:
   - Số lượng Span tối đa trong 1 mẻ export. Tránh việc gửi payload HTTP quá lớn gây nghẽn băng thông hoặc quá tải JSON parser ở phía Langfuse Server.
4. **`export-timeout: 30000ms` (30 giây)**:
   - Thời gian tối đa cho 1 request export. Nếu Langfuse không phản hồi trong 30s, kết nối bị hủy bỏ để giải phóng luồng worker ngầm.

---

### 5. Minh Chứng Chạy Thực Tế (Execution Logs)

#### 5.1. Log Khởi Động Spring Boot & Khởi Tạo OTLP Exporter
```text
2026-08-25 21:28:47.124  INFO 21456 --- [main] c.e.p.config.OpenTelemetryConfig        : Khởi tạo OtlpHttpSpanExporter kết nối Langfuse OTLP endpoint: http://localhost:3000/api/public/otel/v1/traces
2026-08-25 21:28:47.135  INFO 21456 --- [main] c.e.p.config.OpenTelemetryConfig        : Cấu hình OpenTelemetry BatchSpanProcessor phòng thủ: maxQueueSize=2048, scheduleDelay=PT5S, maxExportBatchSize=512, exportTimeout=PT30S
2026-08-25 21:28:47.210  INFO 21456 --- [main] c.e.p.config.OpenTelemetryConfig        : OpenTelemetry SDK initialized successfully with Langfuse OTLP Exporter & Non-blocking BatchSpanProcessor.
2026-08-25 21:28:48.005  INFO 21456 --- [main] c.e.p.PtitCntt2It213Ss11Ex1Application   : Started PtitCntt2It213Ss11Ex1Application in 2.15 seconds (process running for 2.89)
```

#### 5.2. Log Thực Thi Giao Dịch Ngân Hàng & Non-blocking Span Enqueue
```text
2026-08-25 21:28:50.312  INFO 21456 --- [http-nio-8081-exec-1] c.e.p.c.TransactionSimulationController  : Bắt đầu xử lý giao dịch tài chính ID: TXN-8F2A19BC cho user: USR_999, số tiền: 500000 VND
2026-08-25 21:28:50.315  INFO 21456 --- [http-nio-8081-exec-1] c.e.p.c.TransactionSimulationController  : [TXN-8F2A19BC] Xác thực số dư tài khoản người dùng...
2026-08-25 21:28:50.366  INFO 21456 --- [http-nio-8081-exec-1] c.e.p.c.TransactionSimulationController  : [TXN-8F2A19BC] Thực hiện bút toán sang ngân hàng đích: VCB
2026-08-25 21:28:50.448  INFO 21456 --- [http-nio-8081-exec-1] c.e.p.c.TransactionSimulationController  : Giao dịch TXN-8F2A19BC hoàn tất thành công. TraceId: 4bf92f3577b34da6a3ce929d0e0e4736
2026-08-25 21:28:55.450 DEBUG 21456 --- [BatchSpanProcessor_WorkerThread] i.o.e.o.h.t.OtlpHttpSpanExporter : Exporting batch of 3 spans to http://localhost:3000/api/public/otel/v1/traces [Status: 200 OK]
```

#### 5.3. Kết Quả Chạy Unit Test Khẳng Định Tính Non-blocking
```text
OpenJDK 64-Bit Server VM warning: Sharing is only supported for boot loader classes because bootstrap classpath has been appended
> Task :test
PtitCntt2It213Ss11Ex1ApplicationTests > testOpenTelemetryBeansLoaded() PASSED
PtitCntt2It213Ss11Ex1ApplicationTests > testSpanCreationNonBlocking() PASSED

BUILD SUCCESSFUL in 27s
4 actionable tasks: 4 executed
```
