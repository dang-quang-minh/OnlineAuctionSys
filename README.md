# OnlineAuctionSys

Bài tập lớn môn **Lập trình nâng cao** — **Nhóm 7, lớp CS2043_3**.  
Hệ thống đấu giá trực tuyến theo kiến trúc **Client–Server (Java Socket + JSON UTF-8)**, giao diện **JavaFX (MVC + FXML)** và lưu trữ bền vững bằng **SQLite (DAO)**.

---

## Tính năng chính

- **Quản lý người dùng & phân quyền (RBAC):** Đăng ký, đăng nhập (băm mật khẩu SHA-256) với 3 vai trò `BIDDER`, `SELLER`, `ADMIN`. Quản trị viên có màn hình quản lý tài khoản, khóa/mở khóa người dùng có hiệu lực tức thì trên kết nối đang mở.
- **Quản lý sản phẩm đấu giá (CRUD):** Người bán (`SELLER`) thêm, sửa, xóa sản phẩm (`ART`, `ARTIFACT`, `VEHICLE` qua `ProductFactory`); tự động chặn sửa/xóa sản phẩm đang có phiên đấu giá hoạt động.
- **Đấu giá trực tiếp theo thời gian thực:** Nhiều Client đặt giá đồng thời (`ReentrantLock` trên từng `Auction`), broadcast realtime `NEW_BID`, `AUCTION_ENDED`, `AUCTION_LIST("REFRESH")` qua Observer + Socket.
- **Tự động chốt phiên & thanh toán:** Tự động đóng phiên khi hết giờ (`ScheduledExecutorService`), xác định người thắng cuộc, chuyển trạng thái `OPEN → RUNNING → FINISHED → PAID` hoặc `CANCELED` (do Admin hủy).
- **Chức năng nâng cao:**
  - **Anti-sniping:** Đặt giá hợp lệ trong 30 giây cuối tự động gia hạn thêm 30 giây và cập nhật đồng hồ đếm ngược trên Client.
  - **Bid History Visualization:** Biểu đồ đường (`LineChart`) cập nhật biến động giá theo thời gian thực ngay trong phòng đấu giá.
- **Lưu trữ bền vững SQLite (DAO):** Lưu và khôi phục toàn bộ tài khoản, sản phẩm, phiên đấu giá và lịch sử đặt giá vào `data/auction.db` thông qua `DatabaseManager`, `UserDAO`, `ProductDAO`, `AuctionDAO`, `BidDAO`, `SqlStorageRepository`.

---

## Kiến trúc dự án

Dự án tổ chức theo Maven multi-module (JDK 25):

| Module | Vai trò chính |
|---|---|
| `auction-common` | Model nghiệp vụ (`User`, `Product`, `Auction`, `Bid`), `ProductFactory`, Observer contract, Custom Exceptions, DTO và bộ mã hóa/giải mã JSON (`JsonValueCodec`, `NetworkMessageJsonCodec`). |
| `auction-server` | `ServerLauncher`, tầng mạng đa client (`ServerNetwork`, `ClientHandler`, `MessageDispatcher`, `AccountHandler`, `ProductCatalogHandler`), nghiệp vụ (`AuctionManager`, `AuctionHandler`, `AccountService`) và tầng dữ liệu SQLite DAO. |
| `auction-client` | Giao diện JavaFX + FXML (6 màn hình, hỗ trợ Light/Dark theme), `AuctionGateway`, `ClientSession`, `ClientNetwork`. |

### Giao thức mạng (JSON UTF-8 theo dòng)

Mỗi gói tin `NetworkMessage` gửi qua TCP Socket là **đúng 1 dòng JSON UTF-8** kết thúc bằng `\n`:

```json
{"type":"PLACE_BID","payload":{"auctionId":"AUC-12345678","bidderId":"BID-1001","amount":1500000.0}}
```

- Thời điểm (`Instant`) biểu diễn theo chuẩn ISO-8601 UTC; `Enum` biểu diễn bằng tên hằng.
- Tạo phiên đấu giá thống nhất dùng `CREATE_AUCTION` với `CreateAuctionRequestDTO(productId, durationMinutes)` (phút) và phản hồi `CREATE_AUCTION_RESULT` với `ProductResultDTO(auctionId, success, message)`.

---

## Yêu cầu môi trường

- **JDK 25** (khuyến nghị Eclipse Temurin 25).
- Không cần cài Maven sẵn — dự án đi kèm Maven Wrapper (`.\mvnw.cmd` trên Windows, `./mvnw` trên Linux/macOS).

---

## Build, Kiểm thử, Checkstyle & JaCoCo

Từ thư mục gốc của dự án:

```powershell
# Windows PowerShell
.\mvnw.cmd -B clean verify
```

```bash
# Linux / macOS
./mvnw -B clean verify
```

Lệnh trên sẽ biên dịch cả 3 module, chạy toàn bộ bộ kiểm thử JUnit 5 (bao gồm test đa luồng, SQLite restart và E2E 1 Server – 4 Client), kiểm tra **Checkstyle** (`failOnViolation=true`) và ngưỡng độ phủ **JaCoCo ≥ 60%**.

---

## Hướng dẫn chạy ứng dụng (1 Server – nhiều Client)

### 1. Khởi động Server

**Cách 1 (khuyến nghị trên IntelliJ IDEA):**  
Mở file `auction-server/src/main/java/com/auction/app/server/ServerLauncher.java` và bấm nút **Run** (`main`). Server mặc định lắng nghe cổng `5050` và lưu dữ liệu vào `data/auction.db`.

**Cách 2 (dòng lệnh Windows PowerShell):**

```powershell
.\mvnw.cmd -B clean install -DskipTests
.\mvnw.cmd -pl auction-server org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath -DincludeScope=runtime -Dmdep.outputFile=target/runtime-classpath.txt
$serverDeps = Get-Content auction-server\target\runtime-classpath.txt
java -cp "auction-server\target\classes;$serverDeps" com.auction.app.server.ServerLauncher 5050
```

Có thể truyền tham số tùy chọn: `ServerLauncher <port> [duong-dan-file.db]`.

### 2. Khởi động Client (có thể mở nhiều cửa sổ đồng thời)

Giữ Server đang chạy, sau đó mở PowerShell mới tại thư mục gốc:

```powershell
.\run-demo.ps1
```

Lần chạy sau (khi chưa sửa code) có thể mở nhanh thêm nhiều Client bằng:

```powershell
.\run-demo.ps1 -SkipBuild
```

Nếu PowerShell chặn script chưa ký, chạy:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\run-demo.ps1
```

### 3. Kết nối nhiều máy trong mạng LAN

Client đọc địa chỉ máy chủ theo thứ tự ưu tiên:
1. System properties `-Dauction.server.host=... -Dauction.server.port=...`
2. Tệp `server.properties` ở thư mục chạy ứng dụng:
   ```properties
   host=192.168.1.100
   port=5050
   ```
3. Mặc định `localhost:5050`.

### 4. Tài khoản sử dụng khi Demo

- **Quản trị viên (Admin) mặc định:** `admin` / `admin123`
- **Người bán (`SELLER`) & Người mua (`BIDDER`):** Đăng ký tài khoản mới trực tiếp trên màn hình **Đăng ký** của Client; tài khoản và dữ liệu đấu giá được lưu tự động xuống SQLite (`data/auction.db`).
