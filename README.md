# ChatApp2p2 — Ứng dụng Truyền File & Cộng tác P2P Thuần

Ứng dụng desktop truyền file tốc độ cao, nhắn tin, gửi voice/ảnh và cộng tác nhóm theo **mô hình Peer-to-Peer (P2P) thuần**, xây dựng bằng **Java 22**, **JavaFX 22** (giao diện hiện đại với AtlantaFX + Ikonli) và **MongoDB** để lưu trữ bền vững lịch sử & trạng thái phục hồi.

---

## Mục lục

1. [Tổng quan kiến trúc Pure P2P](#1-tổng-quan-kiến-trúc-pure-p2p)
2. [Danh sách tính năng & Phân bổ BE/FE](#2-danh-sách-tính-năng--phân-bổ-befe)
3. [Cấu trúc thư mục & Ranh giới sở hữu](#3-cấu-trúc-thư-mục--ranh-giới-sở-hữu)
4. [Phân chia nhiệm vụ chi tiết (2 thành viên)](#4-phân-chia-nhiệm-vụ-chi-tiết-2-thành-viên)
5. [Giao ước kỹ thuật (Protocol, Threading & MongoDB)](#5-giao-ước-kỹ-thuật-protocol-threading--mongodb)
6. [Quy tắc làm việc & Git Workflow](#6-quy-tắc-làm-việc--git-workflow)
7. [Cài đặt & Chạy dự án](#7-cài-đặt--chạy-dự-án)

---

## 1. Tổng quan kiến trúc Pure P2P

```text
+-------------------------------------------------------------------+
|               FRONTEND LAYER (Member B - JavaFX 22)               |
|  MainWindow | LocalRadar | Chat & D&D | SwarmVisualizer | Preview |
+---------------------------------+---------------------------------+
                                  |  Gọi trực tiếp (CompletableFuture)
                                  v
+-------------------------------------------------------------------+
|                  SHARED CONTRACT LAYER (Cả 2 thống nhất)          |
|  service/* (Interfaces) | model/* (DTOs) | event/AppEventBus      |
+---------------------------------+---------------------------------+
                                  ^  Phát sự kiện bất đồng bộ
                                  |
+-------------------------------------------------------------------+
|               BACKEND LAYER (Member A - Java 22 Core)             |
|  network/ (TCP/UDP) | transfer/ (Chunk/Zip/Recovery) | storage/   |
+-------------------+-----------------------------------+-----------+
                    |                                   |
        TCP / UDP P2P Trực tiếp                  MongoDB Driver Sync
        (Không qua Server trung gian)      (Lịch sử, Nhóm, Checkpoint)
                    v                                   v
            [ Peer B / Nhóm Peer ]              [ MongoDB Instance ]
```

### Nguyên tắc cốt lõi của mô hình Pure P2P trong dự án:
- **Không có Relay Server trung gian:** Mọi peer đều bình đẳng, tự mở TCP Control Server & File Transfer Server để nhận kết nối và chủ động kết nối trực tiếp tới IP/Port của peer khác.
- **Phát hiện ngang hàng không cần cấu hình (Zero-conf Local Radar):** Dùng **UDP Broadcast/Multicast** định kỳ trên mạng LAN để tự động tìm các thiết bị đang chạy ứng dụng.
- **Vai trò của MongoDB:** MongoDB **không** làm server chuyển tiếp tin nhắn hay file. Mỗi node dùng MongoDB (local hoặc URI cấu hình riêng) để lưu bền vững: lịch sử trò chuyện, cấu hình nhóm, lịch sử gửi/nhận file và checkpoint từng chunk phục vụ tính năng **Tạm dừng / Tiếp tục / Tự phục hồi**.

---

## 2. Danh sách tính năng & Phân bổ BE/FE

| # | Tính năng | Trách nhiệm Backend (Member A) | Trách nhiệm Frontend (Member B) |
|---|---|---|---|
| 1 | **Gửi file (Chủ chốt)** | Chia nhỏ chunk (`64KB`), truyền qua TCP song song, kiểm tra toàn vẹn `SHA-256`, xử lý `FILE_OFFER`/`ACCEPT`/`CHUNK`/`ACK`. | Nút chọn file, thanh tiến độ chi tiết, thông báo nhận/từ chối file, hiển thị tốc độ & dung lượng. |
| 2 | **Chat 1-1** | Gửi/nhận `CHAT_TEXT` trực tiếp qua TCP socket tới peer đích, lưu vào MongoDB `chats`. | Giao diện danh sách hội thoại, khung bong bóng chat (bubble), timestamp, trạng thái đã gửi. |
| 3 | **Gửi Voice** | Thu âm micro (`WavAudioRecorder` - 16kHz WAV), gửi binary payload `CHAT_VOICE` qua P2P. | Nút nhấn-giữ/toggle ghi âm, đếm giây live, card phát voice ngay trong khung chat (`MediaPlayer`). |
| 4 | **Hiển thị ảnh trong khung chat** | Nén/truyền file ảnh qua `CHAT_IMAGE`, lưu file nhận vào `received_files/` và phát `MessageReceivedEvent`. | Render thumbnail ảnh bo góc ngay trong bong bóng chat, click để phóng to xem chi tiết. |
| 5 | **Kết nối MongoDB** | Quản lý kết nối (`MongoConnectionManager`), cài đặt index và repository CRUD cho các collection. | Hiển thị badge trạng thái MongoDB (Connected/Offline) trên thanh trạng thái & form cấu hình URI ở Settings. |
| 6 | **Tạo nhóm để gửi file** | Đồng bộ danh sách thành viên (`GROUP_INVITE`, `GROUP_SYNC`), fan-out/mesh gửi chat và phân phối file tới nhiều peer trong nhóm. | Dialog tạo nhóm từ danh sách peer, thêm/xóa thành viên, badge nhóm trong sidebar. |
| 7 | **Lịch sử gửi nhận file** | Ghi log `TransferHistoryRecord` vào MongoDB khi xong/lỗi, API tìm kiếm, lọc theo chiều/trạng thái, xóa log. | Màn hình/bảng History: thanh tìm kiếm, bộ lọc (Gửi/Nhận, Thành công/Lỗi), nút mở thư mục chứa file & gửi lại. |
| 8 | **Kéo thả thư mục & Nén tự động (On-the-fly Zipping)** | Nhận danh sách `Path`, tự phát hiện thư mục và nén stream qua `OnTheFlyZipper` (`ZipOutputStream`), hỗ trợ tùy chọn giải nén bên nhận. | Bắt sự kiện Drag & Drop (`DragOver`/`DragDropped`) toàn vùng chat cho file lẻ, nhiều file và thư mục, hiệu ứng dropzone trực quan. |
| 9 | **Quét thiết bị lân cận (Local Radar)** | Mở `DatagramSocket` UDP broadcast `DISCOVER_PING`/`DISCOVER_PONG`, đo RTT latency, tự loại peer timeout. | Giao diện Radar trực quan (hiệu ứng quét vòng tròn / danh sách node LAN kèm IP, port, độ trễ ms, nút kết nối tay). |
| 10 | **Tạm dừng, Tiếp tục & Tự phục hồi** | Lưu BitSet/offset các chunk đã ACK vào MongoDB, xử lý `TRANSFER_PAUSE`/`RESUME`, tự reconnect theo backoff khi rớt mạng. | Nút Pause / Resume / Cancel trên từng transfer card; hiển thị badge trạng thái `PAUSED` / `RECOVERING (Retry #n)`. |
| 11 | **Theo dõi tiến độ thời gian thực (Swarm Visualizer)** | Thu thập trạng thái từng chunk (`PENDING`, `ACTIVE`, `COMPLETED`, `FAILED`), tốc độ từng peer (`SwarmMetricsTracker`) và bắn `SwarmSnapshotEvent`. | Component `SwarmVisualizerView`: vẽ lưới chunk theo màu thời gian thực, tốc độ MB/s, ETA và biểu đồ luồng từng peer trong nhóm. |
| 12 | **Xem trước nội dung trực tiếp (Live Media Preview)** | Chuẩn bị đường dẫn file tạm/đã nhận, cung cấp metadata loại file an toàn qua model. | `LiveMediaPreviewPane`: xem trước trực tiếp Ảnh, Video (`MediaView`), Audio (`MediaPlayer`), và văn bản/code snippet mà không cần rời app. |

---

## 3. Cấu trúc thư mục & Ranh giới sở hữu

```text
ChatApp2p2/
├── pom.xml                                  # Maven build: Java 22, JavaFX 22, AtlantaFX, Ikonli, MongoDB Sync, Jackson, JUnit 5
├── docker-compose.yml                       # Docker MongoDB 7 (+ profile 'tools' cho Mongo Express UI)
├── docker/
│   └── mongo-init.js                        # Script tự động tạo collections & indexes khi khởi tạo container MongoDB
├── .gitignore                               # Bỏ qua target/, .env, logs/, received_files/, temp_transfers/, IDE files
├── .env.example                             # Mẫu biến môi trường (P2P ports, MongoDB Docker port/URI)
├── README.md                                # Tài liệu dự án, phân công & quy tắc
└── src/
    ├── main/
    │   ├── java/com/p2p/chat/
    │   │   ├── Launcher.java                # [Shared] Entry point tương thích IDE & classpath
    │   │   ├── App.java                     # [Shared/FE] JavaFX Application bootstrap & theme
    │   │   ├── ServiceRegistry.java         # [Shared] Composition root nối Backend Impl -> Frontend
    │   │   ├── config/
    │   │   │   └── AppConfig.java           # [Shared] Đọc application.properties, override & env vars
    │   │   │
    │   │   ├── model/                       # [Shared Contract] DTOs & Enums (PeerInfo, ChatMessage, FileTransferTask, SwarmChunkSnapshot...)
    │   │   ├── event/                       # [Shared Contract] AppEvent (sealed interface) & AppEventBus
    │   │   ├── service/                     # [Shared Contract] Service Interfaces (P2pNodeService, DiscoveryService, ChatService, FileTransferService...)
    │   │   │
    │   │   ├── network/                     # [BACKEND - Member A]
    │   │   │   ├── LocalIdentity.java       #   Định danh node local (peerId, tên, IP, port thực đã bind)
    │   │   │   ├── PeerDirectory.java       #   Gộp trạng thái peer: Radar + TCP session -> PeerDiscovered/PeerLost event
    │   │   │   ├── NetworkUtils.java        #   Chọn IP LAN tốt nhất, liệt kê địa chỉ broadcast
    │   │   │   ├── protocol/                #   PacketType, ProtocolFrame, ProtocolCodec, JsonCodec, *Payload
    │   │   │   ├── tcp/                     #   TcpControlServer, PeerConnection, PeerConnectionManager, FrameHandler
    │   │   │   └── discovery/               #   UdpRadarService (Local Radar UDP PING/PONG)
    │   │   ├── transfer/                    # [BACKEND - Member A]
    │   │   │   ├── ChunkTransferEngine.java #   NIO FileChannel chunk I/O, SHA-256, Pause/Resume, Auto-Recovery, Swarm 250ms publisher
    │   │   │   ├── OnTheFlyZipper.java      #   Streaming buffered zip + progress/cancel + safe unzip (chống Zip-Slip)
    │   │   │   ├── SwarmMetricsTracker.java #   Theo dõi trạng thái từng chunk, tốc độ trượt từng peer & ETA
    │   │   │   ├── TransferCheckpoint.java  #   DTO BitSet checkpoint cho Pause/Resume
    │   │   │   └── TransferCheckpointStore.java # Lưu checkpoint local JSON + mirror lên MongoDB transfer_checkpoints
    │   │   ├── media/                       # [BACKEND - Member A] WavAudioRecorder (javax.sound.sampled)
    │   │   ├── storage/                     # [BACKEND - Member A] MongoConnectionManager & Mongo Repositories
    │   │   ├── service/impl/                # [BACKEND - Member A] Triển khai chi tiết các interface trong service/
    │   │   │
    │   │   └── ui/                          # [FRONTEND - Member B]
    │   │       ├── controller/              #   MainController, RadarController, HistoryController, GroupDialogController...
    │   │       └── component/               #   SwarmVisualizerView, LiveMediaPreviewPane, ChatBubbleCell...
    │   └── resources/
    │       ├── application.properties       # [Shared] Cấu hình mặc định
    │       ├── logback.xml                  # [Shared] Cấu hình Logback (console + rolling file)
    │       ├── fxml/                        # [FRONTEND - Member B] Các file layout FXML
    │       └── css/                         # [FRONTEND - Member B] Stylesheet hiện đại (styles.css)
    └── test/
        └── java/com/p2p/chat/               # Unit tests cho Protocol, Zipper, EventBus, Repositories, ViewModels
```

### Quy tắc ranh giới code (Strict Boundary Rules):
1. **Frontend (`com.p2p.chat.ui.*`)**:
   - **CHỈ** tương tác với `ServiceRegistry`, `com.p2p.chat.service.*`, `com.p2p.chat.model.*`, `com.p2p.chat.event.*`.
   - **CẤM** import `java.net.*`, `com.mongodb.*`, `com.p2p.chat.network.*`, `com.p2p.chat.storage.*`, `com.p2p.chat.transfer.*`.
2. **Backend (`network`, `transfer`, `media`, `storage`, `service.impl`)**:
   - **CẤM** import `javafx.*` hoặc `com.p2p.chat.ui.*`.
   - Mọi cập nhật trạng thái bất đồng bộ gửi lên giao diện **bắt buộc** đi qua `AppEventBus.publish(...)`.

---

## 4. Phân chia nhiệm vụ chi tiết (2 thành viên)

Để hai thành viên làm song song hiệu quả mà không phải chờ đợi nhau, lộ trình chia làm **4 giai đoạn (Mỗi giai đoạn có Integration Checkpoint)**.

### Thành viên A — Backend (Core P2P Network, File Engine & MongoDB)
- **Phase 1: Giao thức P2P & Local Radar** ✅ *Hoàn thành*
  - [x] Hoàn thiện bộ đọc/ghi `ProtocolFrame` (length-prefixed stream framing, kiểm tra Magic `0x50325032`) → `network/protocol/ProtocolCodec`.
  - [x] Triển khai `TcpControlServer` + `PeerConnectionManager` (Handshake `HELLO`/`HELLO_ACK`, quản lý pool kết nối tới các peer bằng **Java 22 Virtual Threads**) → `network/tcp/`.
  - [x] Triển khai `UdpRadarService`: phát broadcast `DISCOVER_PING` định kỳ, trả lời `DISCOVER_PONG`, tính RTT latency, tự xóa peer khi quá `p2p.peer.timeout.ms` → `network/discovery/`.
- **Phase 2: Lõi truyền File tốc độ cao, Nén thư mục & Tự phục hồi** ✅ *Hoàn thành*
  - [x] Hoàn thiện `ChunkTransferEngine`: đọc/ghi chunk qua NIO `FileChannel`, xác thực `SHA-256` cuối phiên truyền, hỗ trợ luồng đồng thời (`transfer.max.concurrent.streams`) → `transfer/ChunkTransferEngine.java`.
  - [x] Nâng cấp `OnTheFlyZipper` thành cơ chế streaming/buffered zip mượt có progress/cancel và giải nén an toàn chống Zip-Slip ở peer nhận (`transfer.auto.unzip.folders`) → `transfer/OnTheFlyZipper.java`.
  - [x] Triển khai **Pause / Resume & Auto-Recovery**: lưu BitSet các chunk đã nhận vào file checkpoint JSON + đồng bộ MongoDB `transfer_checkpoints`, gửi `TRANSFER_PAUSE`/`TRANSFER_RESUME`/`TRANSFER_CANCEL`, tự reconnect khi rớt mạng tạm thời theo `transfer.auto.recovery.backoff.ms` → `transfer/TransferCheckpointStore.java`, `network/protocol/TransferPayloads.java`.
  - [x] Cập nhật `SwarmMetricsTracker` + scheduler bắn `SwarmSnapshotEvent` mỗi 250ms cho Frontend vẽ Swarm Visualizer → `transfer/SwarmMetricsTracker.java`.
- **Phase 3: Chat, Voice, Ảnh & Nhóm P2P** ✅ *Hoàn thành*
  - [x] Hoàn thiện `DefaultChatService` truyền/nhận gói `CHAT_TEXT`, `CHAT_IMAGE`, `CHAT_VOICE` trực tiếp qua socket TCP P2P thật (hỗ trợ cả 1-1 & nhóm, lưu media nhận an toàn, kiểm tra giới hạn dung lượng) → `service/impl/DefaultChatService.java`, `network/protocol/ChatPayloads.java`.
  - [x] Tinh chỉnh `WavAudioRecorder` & `DefaultVoiceService` (xử lý lỗi micro, fallback định dạng PCM, tự dừng khi chạm giới hạn thời lượng `media.voice.max.duration.seconds` và dung lượng `media.voice.max.size.mb`, dọn file rỗng) → `media/WavAudioRecorder.java`.
  - [x] Triển khai `DefaultGroupService`: đồng bộ nhóm (`GROUP_INVITE`, `GROUP_SYNC`, `GROUP_LEAVE`) và cơ chế fan-out gửi tin nhắn + truyền file nhóm qua `DefaultFileTransferService` cho tất cả thành viên online → `service/impl/DefaultGroupService.java`, `network/protocol/GroupPayloads.java`.
- **Phase 4: MongoDB Persistence & Lịch sử** ✅ *Hoàn thành*
  - [x] Triển khai `MongoChatRepository`, `MongoGroupRepository`, `MongoTransferHistoryRepository` và `MongoTransferCheckpointRepository` trên `MongoConnectionManager` (tự tạo index & fallback an toàn khi MongoDB offline) → `storage/`.
  - [x] Hoàn thiện `DefaultHistoryService` (tự động ghi nhận các phiên `COMPLETED`/`FAILED`/`CANCELLED` từ `AppEventBus`, tìm kiếm keyword, lọc theo `TransferDirection`/`TransferStatus`, xóa lịch sử, retry transfer lỗi) → `service/impl/DefaultHistoryService.java`.
  - [x] Hoàn thiện Unit/Integration Test cho framing, zipper, checkpoint resume, chat/nhóm 3-node, MongoDB repositories và transfer 2-node localhost → `src/test/java/com/p2p/chat/`.

### Thành viên B — Frontend (JavaFX 22 UI/UX, Media & Visualization)
- **Phase 1: App Shell hiện đại & Local Radar UI**
  - Thiết kế hệ thống layout hoàn chỉnh trên `MainWindow.fxml` + `styles.css` (AtlantaFX Dark/Light theme switch, Navigation Rail bên trái bằng icon Ikonli Feather, Sidebar Peer/Group, Header & Status pills).
  - Xây dựng màn hình/panel **Local Radar**: hiệu ứng radar quét vòng tròn (`Canvas`/Timeline animation), hiển thị danh sách thiết bị LAN kèm IP, độ trễ (ms), nút **Scan** và modal **Kết nối thủ công qua IP:Port**.
- **Phase 2: Drag & Drop, Transfer Queue & Swarm Visualizer**
  - Hoàn thiện hiệu ứng Drag & Drop toàn cửa sổ chat (nhận file đơn, nhiều file, thư mục kèm popup xác nhận nén thư mục).
  - Xây dựng **Transfer Card** hiện đại: thanh tiến độ mượt, tốc độ (MB/s), thời gian còn lại (ETA), nút **Pause / Resume / Cancel**, badge trạng thái (`ZIPPING`, `RECOVERING`, `COMPLETED`...).
  - Nâng cấp `SwarmVisualizerView`: lưới ô chunk hiển thị real-time theo màu (`PENDING`, `ACTIVE`, `COMPLETED`, `FAILED`), tooltip từng chunk và thanh tốc độ từng peer khi gửi nhóm.
- **Phase 3: Khung Chat đa phương tiện, Voice Recorder & Nhóm**
  - Thiết kế custom `ChatBubbleCell`: phân biệt tin gửi (phải) / tin nhận (trái), hiển thị ảnh thumbnail sắc nét trong khung chat (click để mở xem trước), hiển thị file/folder card có nút "Mở file" / "Xem trước".
  - Xây dựng thanh **Voice Recorder** trực quan (hiệu ứng sóng âm/chấm đỏ nhấp nháy + bộ đếm thời gian) và mini audio player tích hợp ngay trong bubble voice.
  - Xây dựng giao diện **Nhóm**: modal Tạo nhóm (chọn nhiều peer từ Radar), xem thành viên nhóm, mời thêm thành viên, rời nhóm.
- **Phase 4: Live Media Preview, Lịch sử & Cài đặt**
  - Nâng cấp `LiveMediaPreviewPane`: xem trước Ảnh (zoom/fit), Video (`javafx.scene.media.MediaView` + play/pause/seekbar), Audio, và Text/Code/JSON snippet.
  - Xây dựng **History View**: bảng `TableView` lịch sử gửi/nhận, ô tìm kiếm real-time, bộ lọc Gửi/Nhận & Trạng thái, nút mở thư mục chứa file (`Desktop.getDesktop().open(...)`), xóa bản ghi.
  - Xây dựng **Settings Modal/Tab**: đổi Display Name, chọn thư mục lưu mặc định, cấu hình MongoDB URI, chuyển đổi theme Sáng/Tối.

### Lộ trình phối hợp (Integration Checkpoints):
1. **Cuối Phase 1:** Kết nối 2 máy (hoặc 2 instance localhost) qua Local Radar -> hiện peer lên Sidebar Frontend.
2. **Cuối Phase 2:** Kéo thả 1 thư mục vào cửa sổ chat -> Backend nén & gửi chunk -> Frontend vẽ Swarm Visualizer & test ngắt mạng/Pause/Resume.
3. **Cuối Phase 3:** Chat text + ảnh + voice + tạo nhóm 3 peer -> nhận đồng bộ và xem trực tiếp trên Live Media Preview.
4. **Cuối Phase 4:** Tắt app bật lại -> dữ liệu chat, nhóm, lịch sử gửi nhận file khôi phục đầy đủ từ MongoDB.

---

## 5. Giao ước kỹ thuật (Protocol, Threading & MongoDB)

### 5.1. Định dạng gói tin P2P (`ProtocolFrame`)
Mọi dữ liệu gửi qua TCP Socket đều đóng gói theo khung nhị phân length-prefixed để tránh dính gói (TCP packet coalescing):

```text
+----------------+---------------+-------------------+------------------+-------------------+------------------+
| Magic (4 byte) | Type (1 byte) | HeaderLen (4 byte)| Header JSON UTF8 | BinaryLen (4 byte)| Binary Payload   |
|   0x50325032   | PacketType    |        N          |   N bytes        |        M          |   M bytes        |
+----------------+---------------+-------------------+------------------+-------------------+------------------+
```

- `Header JSON` chứa metadata nhẹ (`transferId`, `messageId`, `senderId`, `chunkIndex`, `totalChunks`, `sha256`, `fileName`, `isDirectoryZip`...).
- `Binary Payload` chứa byte thô của chunk file, dữ liệu ảnh, hoặc frame audio WAV (tránh tốn overhead Base64).
- Byte `Type` là **mã cố định** `PacketType.code()` (VD `HELLO=0x10`, `CHAT_TEXT=0x20`, `FILE_CHUNK=0x33`), **không** phải `ordinal()`. Không bao giờ đổi/tái sử dụng mã cũ; thêm loại gói mới thì dùng mã mới.
- Giới hạn an toàn: header ≤ 64 KB, payload ≤ 32 MB (gói vượt giới hạn bị coi là lỗi giao thức và đóng kết nối). Header JSON bỏ qua field lạ để tương thích ngược.

### 5.1b. Vòng đời phiên TCP & Local Radar (Phase 1)
```text
 Peer A (initiator)                         Peer B (acceptor, cổng control 9001)
   |---- HELLO {peerId,name,ports,v=1} ------>|  kiểm tra: không phải chính mình, cùng protocol version
   |<--- HELLO_ACK {peerId,name,ports,v=1} ---|  (hoặc HELLO_REJECT {reason} rồi đóng)
   |============ phiên được đăng ký =========|
   |<----------- HEARTBEAT (mỗi 5s) -------->|  im lặng > 3 x heartbeat => coi như peer chết, đóng phiên
   |------------ BYE ----------------------->|  đóng chủ động
```
- **Mỗi cặp peer chỉ giữ 1 phiên TCP.** Nếu 2 bên quay số cùng lúc, cả hai giữ phiên do peer có `peerId` nhỏ hơn khởi tạo.
- **Local Radar (UDP `9876`)**: socket lắng nghe dùng `SO_REUSEADDR` (nhiều instance cùng máy vẫn chạy được) và một socket probe cổng ngẫu nhiên để nhận `DISCOVER_PONG` riêng. RTT đo bằng `echoNanos` trong PONG.
- Muốn chạy logic Phase 2/3: đăng ký handler qua `PeerConnectionManager.registerHandler(PacketType.X, (from, frame) -> ...)` và gửi bằng `send(peerId, frame)` / `broadcast(frame)` / `getOrConnect(peer)`.

### 5.1c. Hợp đồng sự kiện peer cho Frontend (đã có từ Phase 1)
| Sự kiện / API | Khi nào xảy ra | Frontend nên làm gì |
|---|---|---|
| `PeerDiscoveredEvent(peer)` | Peer mới xuất hiện (Radar hoặc kết nối TCP), thông tin thay đổi, hoặc làm mới RTT tối đa mỗi 10s | **Upsert** theo `peerId` (cập nhật tại chỗ, đừng xóa rồi thêm để không mất selection) |
| `PeerLostEvent(peerId)` | Peer hết hạn trên Radar **và** không còn phiên TCP | Xóa peer khỏi danh sách |
| `PeerInfo.rttLatencyMs()` | `-1` = chưa đo được | Hiển thị "—" thay vì số âm |
| `DiscoveryService.scanNow()` | Bắn 3 PING liên tiếp, trả danh sách sau ~1s | Hiện spinner trong lúc chờ |
| `P2pNodeService.connectManually(host, port)` | Kết nối tay qua IP:Port (khác subnet / mạng chặn broadcast) | Future lỗi => hiện thông báo (`ConnectException`, bị từ chối...) |
| `NodeStatusEvent` | Node khởi động xong / lỗi bind cổng / dừng | Cập nhật badge P2P & MongoDB |

### 5.2. Quy tắc đa luồng (Threading Rules)
- **Backend:** Dùng **Java 22 Virtual Threads** (`Executors.newVirtualThreadPerTaskExecutor()` hoặc `Thread.ofVirtual()`) cho các kết nối TCP, UDP listener và luồng đọc/ghi chunk.
- **Frontend:** Mọi listener đăng ký vào `AppEventBus` hoặc callback từ `CompletableFuture` khi cập nhật `ObservableList` / `Node` JavaFX **BẮT BUỘC** bọc trong `Platform.runLater(() -> { ... })`. Tuyệt đối không chạy tác vụ mạng hoặc I/O nặng trên JavaFX Application Thread.

### 5.3. Quy ước Collection trong MongoDB (`database: chatapp_p2p`)
Schema và indexes bên dưới được khai báo sẵn trong `docker/mongo-init.js` (tự chạy lần đầu khi khởi tạo container MongoDB):
- `chats`: lưu `ChatMessage` (index: `{ conversationId: 1, timestamp: -1 }`).
- `groups`: lưu `GroupRoom` (index: `{ groupId: 1 }` unique).
- `transfer_history`: lưu `TransferHistoryRecord` (index: `{ startedAt: -1 }`, text index: `{ fileName: "text", peerOrGroupName: "text" }`).
- `transfer_checkpoints`: lưu trạng thái resume (`transferId`, `completedChunkIndices`, `totalChunks`, `tempFilePath`, `updatedAt`; index: `{ transferId: 1 }` unique).

---

## 6. Quy tắc làm việc & Git Workflow

### 6.1. Chiến lược nhánh (Branching)
- `main`: Nhánh ổn định, chỉ merge từ `dev` khi hoàn thành xong một Phase và chạy pass toàn bộ test. **Cấm push trực tiếp lên `main`**.
- `dev`: Nhánh tích hợp chung của 2 người.
- Nhánh tính năng cá nhân tạo từ `dev`:
  - Backend: `feat/be-<tên-tính-năng>` (VD: `feat/be-local-radar`, `feat/be-chunk-recovery`)
  - Frontend: `feat/fe-<tên-tính-năng>` (VD: `feat/fe-swarm-visualizer`, `feat/fe-chat-bubbles`)
  - Sửa lỗi: `fix/be-...` hoặc `fix/fe-...`

### 6.2. Quy ước Commit (Conventional Commits)
Cấu trúc: `<type>(<scope>): <mô tả ngắn gọn>`
- `feat(be): implement UDP local radar broadcaster and peer timeout cleanup`
- `feat(fe): add drag-and-drop folder highlight and transfer progress cards`
- `fix(net): handle partial stream read in ProtocolFrame decoder`
- `docs: update MongoDB schema notes in README`
- `test(transfer): add SHA-256 checksum and resume checkpoint tests`

### 6.3. Quy tắc Pull Request & Chống xung đột (Anti-Conflict)
1. **Không tự ý sửa code ngoài vùng sở hữu:** Member A chỉ sửa trong `network/`, `transfer/`, `media/`, `storage/`, `service/impl/`; Member B chỉ sửa trong `ui/`, `resources/fxml/`, `resources/css/`.
2. **Thay đổi Contract phải thống nhất trước:** Mọi chỉnh sửa trong `model/`, `service/`, `event/`, `pom.xml` phải trao đổi và thống nhất cả 2 người trước khi tạo PR vào `dev`.
3. **Review chéo trước khi merge:** Mỗi PR vào `dev` phải được người còn lại review logic/contract và đảm bảo `mvn test` pass 100%.
4. **Pull `dev` thường xuyên** trước khi tách nhánh mới hoặc trước khi mở PR để tránh merge conflict lớn.

### 6.4. Quy tắc Coding & An toàn dữ liệu
- **Java 22 Standard:** Ưu tiên dùng `record` cho DTO bất biến, `switch` expression, `try-with-resources` cho mọi `Socket`, `Stream`, `RandomAccessFile`.
- **Logging:** Dùng `SLF4J` (`LoggerFactory.getLogger(...)`), **không** dùng `System.out.println` hoặc `e.printStackTrace()`.
- **Bảo mật & Rác Git:** Tuyệt đối **không commit** `.env`, `application-local.properties`, thư mục `received_files/`, `temp_transfers/`, `logs/`, hoặc file test binary dung lượng lớn.

---

## 7. Cài đặt & Chạy dự án

### Yêu cầu môi trường
- **JDK:** Java 22 (`java -version` >= 22)
- **Build tool:** Apache Maven 3.9+ (`mvn -version`)
- **Database:** Docker & Docker Compose (`docker compose version`) để chạy MongoDB 7

### 1) Khởi chạy MongoDB bằng Docker
```bash
# Khởi động MongoDB (port 127.0.0.1:27017, tự chạy docker/mongo-init.js tạo DB & indexes)
docker compose up -d

# (Tùy chọn) Bật thêm Mongo Express Web UI tại http://localhost:8081 để xem dữ liệu
docker compose --profile tools up -d

# Kiểm tra trạng thái container (healthy)
docker compose ps

# Dừng container (giữ nguyên dữ liệu trong volume chatapp_mongo_data)
docker compose down

# Xóa sạch dữ liệu MongoDB để chạy lại script init từ đầu (nếu cần reset DB)
docker compose down -v
```

### 2) Cấu hình & Chạy ứng dụng JavaFX
```bash
# 1. Sao chép file mẫu biến môi trường (tùy chọn)
cp .env.example .env

# 2. Chạy biên dịch & unit test
mvn test

# 3. Khởi chạy ứng dụng JavaFX
mvn javafx:run
```

### Mẹo test P2P giữa 2 ứng dụng trên CÙNG 1 máy (Localhost)
Vì 2 instance chạy trên cùng 1 máy không thể bind cùng port TCP `9001`/`9002`, hãy mở 2 terminal và truyền biến môi trường khác port cho instance thứ 2:

**Terminal 1 (Peer A - mặc định):**
```powershell
$env:P2P_DISPLAY_NAME="Alice"
$env:P2P_TCP_PORT="9001"
$env:P2P_FILE_PORT="9002"
$env:P2P_DOWNLOAD_DIR="./received_alice"
mvn javafx:run
```

**Terminal 2 (Peer B - đổi port):**
```powershell
$env:P2P_DISPLAY_NAME="Bob"
$env:P2P_TCP_PORT="9101"
$env:P2P_FILE_PORT="9102"
$env:P2P_DOWNLOAD_DIR="./received_bob"
mvn javafx:run
```

*(Lưu ý: Local Radar hỗ trợ nhiều instance trên cùng 1 máy nhờ `SO_REUSEADDR` + socket probe riêng, nên chỉ cần đổi cổng TCP. Nếu 2 instance không thấy nhau, dùng kết nối tay `127.0.0.1:9101`. Khi test trên 2 máy thật trong cùng mạng Wi-Fi/LAN, cả 2 máy có thể dùng bộ port mặc định giống nhau.)*

> [!IMPORTANT]
> Lần đầu chạy, **Windows Firewall** sẽ hỏi quyền cho `java.exe`: hãy cho phép trên mạng **Private**. Nếu lỡ chặn, mở cổng TCP `9001` và UDP `9876` (hoặc cổng bạn cấu hình), nếu không Radar và kết nối từ máy khác sẽ không hoạt động. Mạng Wi-Fi công cộng/ký túc xá thường chặn broadcast (client isolation) — khi đó dùng kết nối tay IP:Port.
