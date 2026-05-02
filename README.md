# ZiTopup

[English](#english) | [Tiếng Việt](#tieng-viet)

Advanced top-up / recharge plugin for **Paper 1.21.1** — featuring real-money bank QR payments, scratch-card payments, in-game packages, milestones, promotions, leaderboards, and Discord integration.

- **Version**: 4.5.0
- **Java**: 21
- **API**: Paper 1.21.1
- **Repository**: https://github.com/ZiTopUp/ZiTopUp

---

<a id="english"></a>

## English

### Overview
ZiTopup is a complete monetization framework for Vietnamese-style Minecraft servers. Players can top up real money via bank transfer (auto-detected through Sepay / Casso webhooks) or scratch cards (via thesieure.com), then spend the credit on rank packages, fly time, in-game coins, or other shop items. The plugin tracks transactions, awards milestones, runs promotions, and exposes everything to PlaceholderAPI.

### Key Features

#### Payment Methods
- **Bank QR payments** — Generates a dynamic VietQR with a unique transfer-content code per order. Webhook receivers for **Sepay** and **Casso** auto-confirm transfers in real time.
- **Scratch-card payments** — Integrated with [thesieure.com](https://thesieure.com) v2 API for Viettel / Vinaphone / Mobifone / Vinamobi / Zing / Garena / Gate cards.
- **QR maps** — Generates an actual map item with the payment QR rendered on it, so players can scan it inside the game.
- **Pending-transaction boss bar** — A boss bar shows the player how long they have left to complete payment before the order expires.

#### Reward Types
- **Rank packages** — Promotes the player along a configured LuckPerms track for a fixed duration. ZiTopup manages expiry itself (LP nodes are stored without expiry so LuckPerms never auto-removes them). On expiry the player is demoted one step down the track.
- **Fly time** — Grants temporary fly permission for X minutes/hours. Time accumulates if the player tops up again.
- **In-game coins** — Adds balance via Vault, PlayerPoints, CoinsEngine, or ExcellentEconomy.
- **Custom commands** — Each package can run any list of console commands as reward.

#### Progression & Engagement
- **Personal milestones** — Permanent rewards triggered when a player's all-time top-up crosses configured thresholds.
- **Server milestones** — Server-wide monthly totals unlock global rewards for everyone online.
- **Promotions** — Scheduled bonus events (e.g. +20% coins on weekends) with optional persistent boss bar.
- **Leaderboards** — Daily / weekly / monthly / all-time top spenders.
- **Auto-reset scheduler** — Configurable daily / weekly / monthly reset times.
- **Đền bù (compensation)** — Admin command to manually grant package rewards to players whose payment didn't process.

#### Storage
- **H2** (embedded, default) — zero-config, file-based.
- **MySQL / MariaDB** — production-ready, with HikariCP connection pooling.
- **MongoDB** — for distributed setups.

#### Integrations
- **Vault** — generic economy bridge.
- **LuckPerms** — rank track promotion / demotion.
- **PlaceholderAPI** — 40+ `%zitopup_*%` placeholders for scoreboards, holograms, etc.
- **PlayerPoints**, **CoinsEngine**, **ExcellentEconomy** — alternative economy backends.
- **Discord webhook** — embed posted on every successful top-up, with optional role mention.
- **HTTP webhook server** — built-in HTTP endpoint for payment-gateway callbacks and bot integration. Endpoints include `/topup/webhook`, `/topup/webhook/discord`, `/topup/callback/card`, `/topup/catalog`.

### Commands

#### Player command — `/ex` (alias: `/topup`)
| Sub-command | Description |
|---|---|
| `/ex` | Open the main GUI menu |
| `/ex menu` / `/ex xemgoi` | Open the main GUI menu |
| `/ex info <id>` | Show package details |
| `/ex rank <id>` | Buy a rank package |
| `/ex fly <id>` | Buy fly time |
| `/ex bank <amount>` | Generate a bank-transfer QR for the given VND amount |
| `/ex card` | Submit a scratch card |
| `/ex cancel` / `/ex huy` | Cancel current pending payment |
| `/ex history` / `/ex lichsu` | Show personal transaction history |
| `/ex top [daily\|weekly\|monthly\|alltime]` | Leaderboards |
| `/ex milestone` / `/ex mocnap` | Show milestone progress |
| `/ex help` | Show help |

#### Admin command — `/aex`
| Sub-command | Description |
|---|---|
| `/aex reload` | Reload all configuration files |
| `/aex give <player> <package>` | Grant a package's rewards manually |
| `/aex addcoins <player> <amount>` | Add coins via the configured economy |
| `/aex pending` | List pending transactions |
| `/aex process <txnId>` | Manually mark a pending transaction complete |
| `/aex history <player>` | View a player's history |
| `/aex transaction <txnId>` | Show a specific transaction |
| `/aex top [daily\|weekly\|monthly]` | Server leaderboard |
| `/aex resetdaily` / `resetweekly` / `resetmonthly` | Force a reset |
| `/aex cleardata <player>` | Wipe a player's top-up data (requires confirm) |
| `/aex promo list / enable <id> / disable <id>` | Manage promotions |
| `/aex milestone check <player>` | Inspect milestone state |
| `/aex createqr <player> <content>` | Issue a custom QR map item |
| `/aex packages` | List all defined packages |
| `/aex denbu <player> <package>` | Compensation grant |
| `/aex check <player>` | View rank + fly time remaining |
| `/aex removerank <player>` / `removefly <player>` | Remove rank or fly time |
| `/aex addtime <player> <type> <seconds>` | Extend rank or fly duration |

### Permissions
| Node | Default | Description |
|---|---|---|
| `zitopup.use` | `true` | Use player commands |
| `zitopup.admin` | `op` | Use admin commands |
| `zitopup.notify` | `op` | Receive in-game broadcasts on top-up |
| `zitopup.bypass` | `op` | Bypass package permission requirements |

### Placeholders (PlaceholderAPI)
A small selection — see [`TopupPlaceholders.java`](src/main/java/com/zitopup/placeholders/TopupPlaceholders.java) for the full list.

```
%zitopup_total%                       all-time top-up (VND)
%zitopup_daily% / _weekly% / _monthly%   timeframe totals
%zitopup_rank_total%                  leaderboard position
%zitopup_top_total_<n>%               nth top spender's name
%zitopup_top_total_amount_<n>%        nth top spender's amount
%zitopup_fly_remaining%               formatted fly time left
%zitopup_lp_rank% / _expiry / _expiry_date / _permanent / _expired
%zitopup_milestone_progress%          "3/10"
%zitopup_milestone_next_name%         next milestone name
%zitopup_server_total%                server monthly total
%zitopup_active_promo_name%           current promotion display name
%zitopup_coin_balance% / _coin_system%
```

### Configuration files
Generated under `plugins/ZiTopup/` on first run.

| File | Purpose |
|---|---|
| `config.yml` | Main config: database, webhooks, Discord, hooks, LuckPerms, boss bar, reset schedule, formatting |
| `messages.yml` | All player-facing message strings |
| `milestones.yml` | Personal milestone thresholds and rewards |
| `server-milestones.yml` | Server-wide monthly milestones |
| `promos.yml` | Promotion schedules |
| `shop/bank.yml` | Bank-transfer payment config (Sepay / Casso credentials, account info, content prefix) |
| `shop/packages.yml` | Rank packages |
| `shop/fly_sell.yml` | Fly-time packages |
| `shop/coin.yml` | Coin and card-denomination packages |

### Installation
1. Place `ZiTopup-4.5.0.jar` into the server's `plugins/` folder.
2. Start the server once to generate default configs.
3. Edit `config.yml` (database, webhook, Discord, hooks).
4. Edit `shop/bank.yml` (bank account, Sepay / Casso credentials).
5. Run `/aex reload`.

### Build from source
```bash
git clone https://github.com/ZiTopUp/ZiTopUp.git
cd ZiTopUp
mvn clean package
```
Artifact: `target/ZiTopup-4.5.0.jar` (shaded JAR with all required libraries relocated under `com.zitopup.libs.*`).

### Soft-depend plugins
- Vault, LuckPerms, PlaceholderAPI, PlayerPoints, CoinsEngine, ExcellentEconomy

---

<a id="tieng-viet"></a>

## Tiếng Việt

### Giới thiệu
ZiTopup là plugin nạp tiền hoàn chỉnh dành cho server Minecraft Việt Nam. Người chơi có thể nạp tiền thật qua chuyển khoản ngân hàng (tự động xác nhận qua webhook **Sepay** / **Casso**) hoặc thẻ cào (qua **thesieure.com**), sau đó dùng số dư mua rank, fly time, coin in-game hay vật phẩm shop khác. Plugin lưu lịch sử giao dịch, trao thưởng mốc nạp, chạy khuyến mãi và xuất tất cả dữ liệu qua PlaceholderAPI.

### Tính năng chính

#### Phương thức thanh toán
- **Chuyển khoản ngân hàng** — Tạo VietQR động với mã nội dung chuyển khoản duy nhất cho từng đơn. Webhook nhận từ **Sepay** và **Casso** tự động xác nhận giao dịch real-time.
- **Thẻ cào** — Tích hợp [thesieure.com](https://thesieure.com) API v2, hỗ trợ Viettel / Vinaphone / Mobifone / Vinamobi / Zing / Garena / Gate.
- **QR map** — Tạo vật phẩm map có hiển thị QR thanh toán, người chơi có thể quét trực tiếp trong game.
- **Bossbar đơn chờ** — Hiển thị thời gian còn lại của giao dịch đang chờ thanh toán.

#### Loại phần thưởng
- **Gói rank** — Thăng người chơi theo track LuckPerms đã cấu hình trong khoảng thời gian xác định. Plugin tự quản lý hết hạn (node LP lưu không có expiry để LuckPerms không tự xóa). Khi hết hạn người chơi bị giảm xuống 1 bậc trong track.
- **Fly time** — Cấp quyền bay tạm thời theo giờ/phút. Cộng dồn nếu nạp thêm.
- **Coin in-game** — Cộng dư qua Vault, PlayerPoints, CoinsEngine hoặc ExcellentEconomy.
- **Lệnh tùy chọn** — Mỗi gói có thể chạy danh sách lệnh console bất kỳ làm phần thưởng.

#### Tiến trình & gắn kết
- **Mốc nạp cá nhân** — Phần thưởng vĩnh viễn khi tổng nạp toàn thời gian vượt ngưỡng cấu hình.
- **Mốc nạp server** — Tổng nạp toàn server theo tháng mở khóa phần thưởng cho mọi người chơi online.
- **Khuyến mãi** — Sự kiện bonus theo lịch (ví dụ +20% coin cuối tuần), kèm bossbar tùy chọn.
- **Bảng xếp hạng** — Top nạp theo ngày / tuần / tháng / toàn thời gian.
- **Lịch tự reset** — Cấu hình giờ reset hàng ngày / tuần / tháng.
- **Đền bù** — Lệnh admin trao thưởng gói thủ công cho người chơi giao dịch không xử lý được.

#### Lưu trữ
- **H2** (embedded, mặc định) — không cần cấu hình, dạng file.
- **MySQL / MariaDB** — production-ready, dùng HikariCP connection pool.
- **MongoDB** — cho hệ thống phân tán.

#### Tích hợp
- **Vault** — kết nối economy chung.
- **LuckPerms** — thăng/hạ rank theo track.
- **PlaceholderAPI** — hơn 40 placeholder `%zitopup_*%` cho scoreboard, hologram...
- **PlayerPoints**, **CoinsEngine**, **ExcellentEconomy** — economy thay thế.
- **Discord webhook** — gửi embed lên Discord mỗi lần nạp thành công, hỗ trợ mention role.
- **HTTP webhook server** — server HTTP nội bộ nhận callback từ cổng thanh toán + tích hợp bot. Endpoint: `/topup/webhook`, `/topup/webhook/discord`, `/topup/callback/card`, `/topup/catalog`.

### Lệnh

#### Lệnh người chơi — `/ex` (alias: `/topup`)
| Lệnh con | Mô tả |
|---|---|
| `/ex` | Mở GUI chính |
| `/ex menu` / `/ex xemgoi` | Mở GUI chính |
| `/ex info <id>` | Xem chi tiết gói |
| `/ex rank <id>` | Mua gói rank |
| `/ex fly <id>` | Mua fly time |
| `/ex bank <số tiền>` | Tạo QR chuyển khoản với số tiền VND |
| `/ex card` | Nạp thẻ cào |
| `/ex cancel` / `/ex huy` | Hủy giao dịch đang chờ |
| `/ex history` / `/ex lichsu` | Xem lịch sử nạp cá nhân |
| `/ex top [daily\|weekly\|monthly\|alltime]` | Bảng xếp hạng |
| `/ex milestone` / `/ex mocnap` | Xem tiến độ mốc nạp |
| `/ex help` | Trợ giúp |

#### Lệnh admin — `/aex`
| Lệnh con | Mô tả |
|---|---|
| `/aex reload` | Reload toàn bộ config |
| `/aex give <player> <package>` | Trao gói thủ công |
| `/aex addcoins <player> <amount>` | Cộng coin qua economy đang dùng |
| `/aex pending` | Liệt kê giao dịch chờ |
| `/aex process <txnId>` | Đánh dấu giao dịch chờ là hoàn tất thủ công |
| `/aex history <player>` | Xem lịch sử của người chơi |
| `/aex transaction <txnId>` | Xem chi tiết giao dịch |
| `/aex top [daily\|weekly\|monthly]` | Bảng xếp hạng server |
| `/aex resetdaily` / `resetweekly` / `resetmonthly` | Reset thủ công |
| `/aex cleardata <player>` | Xóa data nạp của 1 người (có confirm) |
| `/aex promo list / enable <id> / disable <id>` | Quản lý khuyến mãi |
| `/aex milestone check <player>` | Kiểm tra mốc nạp |
| `/aex createqr <player> <content>` | Tạo QR map tùy chọn |
| `/aex packages` | Liệt kê tất cả gói |
| `/aex denbu <player> <package>` | Đền bù |
| `/aex check <player>` | Xem rank + fly time còn lại |
| `/aex removerank <player>` / `removefly <player>` | Xóa rank / fly |
| `/aex addtime <player> <type> <seconds>` | Cộng thêm thời gian rank/fly |

### Quyền (Permissions)
| Node | Mặc định | Mô tả |
|---|---|---|
| `zitopup.use` | `true` | Dùng các lệnh người chơi |
| `zitopup.admin` | `op` | Dùng các lệnh admin |
| `zitopup.notify` | `op` | Nhận thông báo broadcast khi có người nạp |
| `zitopup.bypass` | `op` | Bỏ qua yêu cầu permission của gói |

### Placeholder (PlaceholderAPI)
Một phần — xem đầy đủ trong [`TopupPlaceholders.java`](src/main/java/com/zitopup/placeholders/TopupPlaceholders.java).

```
%zitopup_total%                       tổng nạp (VND)
%zitopup_daily% / _weekly% / _monthly%   tổng theo khung thời gian
%zitopup_rank_total%                  vị trí trên BXH
%zitopup_top_total_<n>%               tên người ở vị trí n
%zitopup_top_total_amount_<n>%        số tiền của người ở vị trí n
%zitopup_fly_remaining%               thời gian fly còn lại
%zitopup_lp_rank% / _expiry / _expiry_date / _permanent / _expired
%zitopup_milestone_progress%          "3/10"
%zitopup_milestone_next_name%         tên mốc nạp tiếp theo
%zitopup_server_total%                tổng nạp server theo tháng
%zitopup_active_promo_name%           tên khuyến mãi đang chạy
%zitopup_coin_balance% / _coin_system%
```

### File cấu hình
Tự sinh trong `plugins/ZiTopup/` lần chạy đầu tiên.

| File | Mục đích |
|---|---|
| `config.yml` | Config chính: database, webhook, Discord, hooks, LuckPerms, bossbar, lịch reset, format |
| `messages.yml` | Toàn bộ tin nhắn hiển thị cho người chơi |
| `milestones.yml` | Mốc nạp cá nhân |
| `server-milestones.yml` | Mốc nạp server theo tháng |
| `promos.yml` | Lịch khuyến mãi |
| `shop/bank.yml` | Cấu hình thanh toán ngân hàng (Sepay / Casso, tài khoản, prefix nội dung) |
| `shop/packages.yml` | Gói rank |
| `shop/fly_sell.yml` | Gói fly time |
| `shop/coin.yml` | Gói coin và mệnh giá thẻ cào |

### Cài đặt
1. Đặt file `ZiTopup-4.5.0.jar` vào thư mục `plugins/` của server.
2. Khởi động server 1 lần để sinh config mặc định.
3. Sửa `config.yml` (database, webhook, Discord, hooks).
4. Sửa `shop/bank.yml` (tài khoản ngân hàng, credentials Sepay / Casso).
5. Chạy `/aex reload`.

### Build từ source
```bash
git clone https://github.com/ZiTopUp/ZiTopUp.git
cd ZiTopUp
mvn clean package
```
Output: `target/ZiTopup-4.5.0.jar` (shaded JAR với các thư viện được relocate sang `com.zitopup.libs.*`).

### Plugin soft-depend
- Vault, LuckPerms, PlaceholderAPI, PlayerPoints, CoinsEngine, ExcellentEconomy

---

## License
All rights reserved © ZiTopUp.
