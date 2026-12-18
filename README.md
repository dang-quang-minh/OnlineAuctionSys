# OnlineAuctionSys

[![Java CI with Maven](https://github.com/dang-quang-minh/OnlineAuctionSys/actions/workflows/ci.yml/badge.svg)](https://github.com/dang-quang-minh/OnlineAuctionSys/actions/workflows/ci.yml)

Bài tập lớn môn **Lập trình nâng cao** — **Nhóm 7, lớp CS2043_3**.

---

## 1. Mô tả bài toán & Phạm vi hệ thống

### Bài toán
**OnlineAuctionSys** là hệ thống đấu giá trực tuyến đa người dùng theo kiến trúc **Client–Server**. Hệ thống cho phép người bán quản lý danh mục sản phẩm và mở phiên đấu giá theo thời lượng định trước; nhiều người mua cùng tham gia đặt giá cạnh tranh theo thời gian thực; máy chủ kiểm soát tính hợp lệ, xử lý xung đột khi có nhiều lượt đặt giá đồng thời, tự động chốt phiên khi hết giờ, xác định người thắng cuộc và lưu trữ bền vững toàn bộ dữ liệu. Quản trị viên có thể giám sát sàn, khóa/mở khóa tài khoản hoặc hủy phiên bất thường.

### Phạm vi hệ thống
- **Trong phạm vi triển khai:**
  - Mô hình Desktop Client (JavaFX MVC + FXML) kết nối TCP Socket dùng giao thức JSON UTF-8 tới máy chủ tập trung (hỗ trợ chạy cục bộ `localhost` và nhiều máy trong cùng mạng LAN).
  - Quản lý người dùng & phân quyền 3 vai trò (`BIDDER`, `SELLER`, `ADMIN`), quản lý sản phẩm CRUD (`ART`, `ARTIFACT`, `VEHICLE`), vòng đời phiên đấu giá (`OPEN → RUNNING → FINISHED → PAID / CANCELED`), chống mở nhiều phiên song song hoặc mở lại sản phẩm đã bán.
  - Xử lý đấu giá đồng thời (`ReentrantLock`), cập nhật thời gian thực qua Observer + Socket, tự động đóng phiên (`ScheduledExecutorService`), lưu/khôi phục bền vững bằng SQLite DAO (`data/auction.db`).
  - 2 chức năng nâng cao: **Anti-sniping (+30 giây)** và **Bid History Visualization (biểu đồ `LineChart` realtime)**.
  - Kiểm thử tự động (JUnit 5 + Mockito), Checkstyle, JaCoCo (`>= 60%`) và GitHub Actions CI.
- **Ngoài phạm vi:**
  - Thanh toán được mô phỏng bằng bước xác nhận nội bộ (`FINISHED → PAID`), không tích hợp cổng thanh toán ngân hàng thực tế.
  - Chức năng tùy chọn *Auto-Bidding* không nằm trong phạm vi bản nộp hiện tại.

---

## 2. Công nghệ sử dụng, Môi trường chạy & Yêu cầu cài đặt

### Công nghệ sử dụng

| Thành phần | Công nghệ / Thư viện |
|---|---|
| Ngôn ngữ & nền tảng | **Java 25** (JDK 25) |
| Giao diện Desktop (GUI) | **JavaFX 25** (`javafx-controls`, `javafx-fxml`), FXML, CSS (MVC, Light/Dark theme) |
| Giao tiếp mạng | **Java TCP Socket** + giao thức **JSON UTF-8 theo dòng** (`JsonValueCodec`, `NetworkMessageJsonCodec`) |
| Cơ sở dữ liệu | **SQLite** qua `sqlite-jdbc 3.45.3.0` + mô hình DAO (`DatabaseManager`, `UserDAO`, `ProductDAO`, `AuctionDAO`, `BidDAO`) |
| Build & quản lý thư viện | **Maven Multi-module** + Maven Wrapper (`mvnw.cmd` / `mvnw`) |
| Kiểm thử & chất lượng mã | **JUnit 5** (`5.14.0`), **Mockito** (`5.20.0`), **Checkstyle** (`3.6.0`, `failOnViolation=true`), **JaCoCo** (`0.8.14`, `>= 60%`) |
| CI/CD | **GitHub Actions** (`.github/workflows/ci.yml`) |

### Môi trường & Yêu cầu cài đặt
- **JDK 25** (khuyến nghị Eclipse Temurin 25). Kiểm tra bằng lệnh `java -version`.
- **Hệ điều hành:** Windows 10/11 (khuyến nghị khi dùng `run-demo.ps1`) hoặc Linux/macOS.
- **Maven:** Không cần cài đặt sẵn — dự án đi kèm Maven Wrapper (`.\mvnw.cmd` trên Windows, `./mvnw` trên Linux/macOS).
- **Kết nối Internet:** Cần có ở lần build đầu tiên để Maven tự động tải các thư viện (`JavaFX 25`, `sqlite-jdbc`, `JUnit 5`, `Mockito`).

### Tải mã nguồn
```bash
git clone https://github.com/dang-quang-minh/OnlineAuctionSys.git
cd OnlineAuctionSys
```

---

## 3. Cấu trúc thư mục & Các module chính

```text
OnlineAuctionSys/
├── .github/workflows/ci.yml          # Pipeline CI: build, test, Checkstyle & JaCoCo
├── auction-common/                   # Module dùng chung: Model, DTO, JSON Codec, Observer, Exception
│   └── src/main/java/com/auction/app/common/
│       ├── dto/                      # Các DTO record, NetworkMessage, JsonValueCodec, NetworkMessageJsonCodec
│       ├── exception/                # BaseAppException, InvalidBidException, AuctionClosedException, AuthenticationException
│       ├── model/                    # Auction, AuctionStatus, Bid, user/ (User, Admin, Seller, Bidder), product/ (Product, Art, Artifact, Vehicle, ProductFactory)
│       └── observer/                 # Subject, Observer
├── auction-server/                   # Module máy chủ: Socket đa luồng, nghiệp vụ đấu giá, SQLite DAO
│   └── src/main/java/com/auction/app/server/
│       ├── ServerLauncher.java       # Điểm vào khởi chạy Server & đồng bộ snapshot SQLite
│       ├── dao/                      # DatabaseManager, UserDAO, ProductDAO, AuctionDAO, BidDAO
│       ├── network/                  # ServerNetwork, ClientHandler, MessageDispatcher, AccountHandler, ProductCatalogHandler
│       ├── repository/               # StorageRepository, SqlStorageRepository, AuctionDataSnapshot
│       └── service/                  # AuctionManager, AuctionHandler, AccountService
├── auction-client/                   # Module giao diện JavaFX (MVC + FXML)
│   └── src/main/
│       ├── java/com/auction/app/client/
│       │   ├── Launcher.java         # Điểm vào chạy ứng dụng Desktop JavaFX
│       │   ├── controller/           # Login, Signup, MainPage, AuctionRoom, SellerProduct, AdminUser
│       │   ├── network/              # AuctionGateway, ClientSession, ClientNetwork, MessageListener
│       │   └── view/                 # ViewNavigator, ThemeManager, DialogStyler
│       └── resources/.../view/       # 6 file .fxml và styles.css
├── Sơ đồ lớp và phân công công việc/ # Tài liệu thiết kế và sơ đồ UML tổng hợp (UML-tong-hop.png)
├── checkstyle.xml                    # Bộ quy tắc coding convention
├── pom.xml                           # Maven parent POM
├── run-demo.ps1                      # Script PowerShell build & mở nhanh Client trên Windows
└── server.properties                 # Cấu hình địa chỉ host/port kết nối Server (dùng cho LAN)
```

### Tóm tắt 3 module Maven

| Module | Vai trò chính |
|---|---|
| `auction-common` | Lớp miền nghiệp vụ (`User`, `Product`, `Auction`, `Bid`), `ProductFactory`, hợp đồng `Subject`/`Observer`, 4 custom exceptions, các DTO record và bộ mã hóa/giải mã JSON UTF-8 (`JsonValueCodec`, `NetworkMessageJsonCodec`). |
| `auction-server` | `ServerLauncher`, tầng mạng đa client (`ServerNetwork`, `ClientHandler`, `MessageDispatcher`, `AccountHandler`, `ProductCatalogHandler`), nghiệp vụ (`AuctionManager`, `AuctionHandler`, `AccountService`) và tầng lưu trữ SQLite DAO (`SqlStorageRepository`, 4 DAO, `DatabaseManager`). |
| `auction-client` | Giao diện JavaFX + FXML (6 màn hình, hỗ trợ Light/Dark theme), `AuctionGateway`, `ClientSession`, `ClientNetwork`. |

### Giao thức mạng (JSON UTF-8 theo dòng)
Mỗi gói tin `NetworkMessage` truyền qua TCP Socket là **đúng 1 dòng JSON UTF-8** kết thúc bằng `\n`:

```json
{"type":"PLACE_BID","payload":{"auctionId":"AUC-12345678","bidderId":"BID-1001","amount":1500000.0}}
```

- Thời điểm (`Instant`) biểu diễn theo chuẩn ISO-8601 UTC; `Enum` biểu diễn bằng tên hằng.
- Tạo phiên đấu giá thống nhất dùng `CREATE_AUCTION` với `CreateAuctionRequestDTO(productId, durationMinutes)` (tính bằng phút) và phản hồi `CREATE_AUCTION_RESULT` với `ProductResultDTO(auctionId, success, message)`.

### Sơ đồ lớp tổng hợp (UML)
[![Sơ đồ lớp UML tổng hợp](S%C6%A1%20%C4%91%E1%BB%93%20l%E1%BB%9Bp%20v%C3%A0%20ph%C3%A2n%20c%C3%B4ng%20c%C3%B4ng%20vi%E1%BB%87c/UML-tong-hop.png)](S%C6%A1%20%C4%91%E1%BB%93%20l%E1%BB%9Bp%20v%C3%A0%20ph%C3%A2n%20c%C3%B4ng%20c%C3%B4ng%20vi%E1%BB%87c/UML-tong-hop.png)

---

## 4. Câu lệnh Build, Kiểm thử & Hướng dẫn chạy Server / Client

### 4.1. Build, chạy Unit/Integration Test, Checkstyle & JaCoCo

Từ thư mục gốc của dự án:

```powershell
# Windows PowerShell
.\mvnw.cmd -B clean verify
```

```bash
# Linux / macOS
./mvnw -B clean verify
```

Lệnh trên sẽ biên dịch cả 3 module, chạy toàn bộ bộ kiểm thử JUnit 5 (bao gồm test đa luồng concurrent bidding, SQLite restart và E2E 1 Server – 4 Client), kiểm tra **Checkstyle** (`failOnViolation=true`) và xác minh ngưỡng độ phủ **JaCoCo ≥ 60%**.

---

### 4.2. Hướng dẫn chạy chương trình theo thứ tự (1 Server – nhiều Client)

> **Thứ tự bắt buộc:** luôn khởi động **Server trước**, chờ Server lắng nghe trên cổng `5050`, sau đó mới mở **1 hoặc nhiều Client**.

#### Bước 1: Khởi động Server (chạy trước)

**Cách 1 — Chạy bằng dòng lệnh (Windows PowerShell):**
```powershell
.\mvnw.cmd -B -pl auction-server -am clean package -DskipTests
java -jar auction-server\target\auction-server.jar 5050
```

Tham số tùy chọn: `ServerLauncher [port] [duong-dan-file.db]` (mặc định cổng `5050` và lưu SQLite tại `data/auction.db`).
GitHub Actions cũng lưu file `auction-server.jar` trong artifact `auction-server` sau khi CI build thành công.

**Cách 2 — Chạy trên IntelliJ IDEA:**  
Mở `auction-server/src/main/java/com/auction/app/server/ServerLauncher.java` và bấm nút **Run** (`main`).

Khi cửa sổ Console hiển thị dòng sau là Server đã sẵn sàng — **giữ nguyên cửa sổ này không tắt**:
```text
Auction server listening on port 5050
```

#### Bước 2: Khởi động Client (có thể mở nhiều cửa sổ đồng thời)

Giữ Server đang chạy, mở cửa sổ PowerShell mới tại thư mục gốc dự án:

**Cách 1 — Chạy bằng dòng lệnh (Windows PowerShell):**
```powershell
# Mở cửa sổ Client đầu tiên (tự build nếu cần và khởi chạy JavaFX)
.\run-demo.ps1
```

Để mở thêm **Client thứ 2, thứ 3, thứ 4...** trên cùng máy tính, mở thêm tab PowerShell mới và chạy:
```powershell
.\run-demo.ps1 -SkipBuild
```

Nếu Windows PowerShell chặn script chưa ký, chạy:
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\run-demo.ps1
```

**Cách 2 — Chạy trên IntelliJ IDEA:**  
Mở `auction-client/src/main/java/com/auction/app/client/Launcher.java` và bấm nút **Run** (`main`).  
*(Để mở nhiều cửa sổ Client cùng lúc trong IntelliJ: vào **Edit Configurations...** của `Launcher` → **Modify options** → tích **Allow multiple instances**.)*

#### Bước 3: Kết nối nhiều máy trong cùng mạng LAN (tùy chọn khi demo đa máy)

1. Chọn **1 máy duy nhất** chạy `ServerLauncher` (mặc định `ServerSocket(5050)` đã lắng nghe trên mọi card mạng `0.0.0.0:5050`).
2. Trên máy Server, mở PowerShell gõ `ipconfig` để lấy `IPv4 Address` (ví dụ `192.168.1.15`). Nếu Windows Firewall chặn cổng `5050`, mở PowerShell (Admin) chạy:
   ```powershell
   netsh advfirewall firewall add rule name="OnlineAuctionSys 5050" dir=in action=allow protocol=TCP localport=5050
   ```
3. Trên các máy Client còn lại (**không** chạy `ServerLauncher`), chỉnh file `server.properties` ở thư mục chạy ứng dụng:
   ```properties
   host=192.168.1.15
   port=5050
   ```
   *(Thứ tự ưu tiên đọc cấu hình của Client: System properties `-Dauction.server.host=... -Dauction.server.port=...` → file `server.properties` → mặc định `localhost:5050`.)*

#### Bước 4: Tài khoản & dữ liệu khi sử dụng / Demo

- **Quản trị viên (`ADMIN`) mặc định:** `admin` / `admin123`
- **Người bán (`SELLER`) & Người mua (`BIDDER`):** Bấm **Đăng ký** trực tiếp trên giao diện Client để tạo tài khoản mới.
- **Lưu trữ & Reset dữ liệu:** Toàn bộ tài khoản, sản phẩm, phiên đấu giá và lịch sử đặt giá tự động lưu vào `data/auction.db` và khôi phục nguyên vẹn khi khởi động lại Server. Để reset sạch dữ liệu trước khi demo, tắt Server và xóa file `data/auction.db`.

---

## 5. Danh sách chức năng đã hoàn thành

### Chức năng bắt buộc
- [x] **Thiết kế OOP chuẩn:** Đóng gói, kế thừa, trừu tượng, đa hình với hệ thống phân cấp `User` (`Bidder`, `Seller`, `Admin`), `Product` (`Art`, `Artifact`, `Vehicle`), `Auction`, `Bid`.
- [x] **Design Patterns:** **Singleton** (`AuctionManager`, `ClientSession`, `AuctionGateway`), **Factory Method** (`ProductFactory`), **Observer** (`Subject`, `Observer` cho realtime broadcast và lưu snapshot).
- [x] **Quản lý người dùng & phân quyền (RBAC):** Đăng ký, đăng nhập (băm mật khẩu SHA-256), xác thực dữ liệu đầu vào; Admin có màn hình quản lý, tìm kiếm/lọc người dùng và khóa/mở khóa tài khoản có hiệu lực tức thì trên kết nối đang mở.
- [x] **Quản lý sản phẩm đấu giá (CRUD) & vòng đời sản phẩm:** Người bán thêm, sửa, xóa sản phẩm theo 3 danh mục; tự động chặn sửa/xóa khi sản phẩm đang đấu giá, chặn mở 2 phiên song song cho cùng 1 sản phẩm và chặn mở bán lại sản phẩm đã có người thắng/đã thanh toán.
- [x] **Tham gia đấu giá realtime & xử lý đồng thời (Concurrency):** Nhiều Client đặt giá đồng thời được đồng bộ bằng `ReentrantLock` trên từng `Auction` (chống race condition / lost update, 2 lượt đặt cùng mức giá chỉ chấp nhận đúng 1 lượt), broadcast tức thì `NEW_BID`, `AUCTION_ENDED`, `AUCTION_LIST("REFRESH")`.
- [x] **Kết thúc phiên & thanh toán:** Tự động chốt phiên khi hết hạn (`ScheduledExecutorService`), xác định người thắng cuộc, chuyển trạng thái `OPEN → RUNNING → FINISHED → PAID` hoặc `CANCELED` (do Admin hủy).
- [x] **Xử lý lỗi & ngoại lệ:** 4 custom exceptions (`BaseAppException`, `InvalidBidException`, `AuctionClosedException`, `AuthenticationException`), kiểm tra lỗi đầy đủ trên cả Client và Server, hiển thị thông báo rõ ràng trên UI.
- [x] **Giao diện GUI JavaFX (MVC + FXML):** 6 màn hình hoàn chỉnh (`login`, `signup`, `main-page`, `auction-room`, `seller-product`, `admin-users`), hỗ trợ Light/Dark theme, tìm kiếm, lọc theo trạng thái và sắp xếp danh sách phiên.
- [x] **Lưu trữ bền vững SQLite (DAO):** Lưu tự động theo transaction và khôi phục đầy đủ sau khi tắt/mở lại Server (kể cả tự động chốt các phiên hết hạn trong thời gian Server tắt).
- [x] **Kiểm thử & CI/CD:** Bộ Unit Test, Integration Test, Concurrency Test, SQLite Restart Test và E2E Test (1 Server – 4 Client) với JUnit 5 + Mockito; Checkstyle (`failOnViolation=true`), JaCoCo (`>= 60%`) và GitHub Actions CI.

### Chức năng nâng cao (tùy chọn)
- [x] **Anti-sniping (+30 giây):** Khi có lượt đặt giá hợp lệ trong 30 giây cuối, hệ thống tự động gia hạn thêm 30 giây, phát tín hiệu đồng bộ và cập nhật đồng hồ đếm ngược trực tiếp trên phòng đấu giá của mọi Client.
- [x] **Bid History Visualization:** Biểu đồ đường (`LineChart`) ngay trong phòng đấu giá cập nhật biến động mức giá theo thời gian thực kèm tooltip hiển thị mốc thời gian và số tiền từng lượt đặt.
- [ ] *Auto-Bidding:* Không triển khai trong phạm vi hiện tại.

---

## 6. Video demo

> *(Đang cập nhật — thay link YouTube hoặc Google Drive công khai vào dòng dưới sau khi quay xong)*
>
> **Link video demo (4–6 phút):** `[Chèn link video demo tại đây]`

Nội dung video demo dự kiến gồm:
1. Khởi động Server (`ServerLauncher`) và mở đồng thời nhiều cửa sổ Client (`ADMIN`, `SELLER`, `BIDDER 1`, `BIDDER 2`).
2. Luồng nghiệp vụ chính: đăng ký/đăng nhập, Seller CRUD sản phẩm & mở phiên, Bidder đặt giá realtime, chốt phiên & thanh toán, Admin quản lý/khóa tài khoản và hủy phiên.
3. Các tình huống kỹ thuật trọng tâm: xử lý lỗi/ngoại lệ (đặt giá thấp hơn giá hiện tại, trùng mức giá, thao tác khi tài khoản bị khóa, sửa sản phẩm đang đấu giá), **Concurrent Bidding**, **Realtime Update**, **Anti-sniping (+30s)**, **Biểu đồ giá `LineChart`** và tắt/mở lại Server kiểm chứng lưu trữ bền vững **SQLite**.
