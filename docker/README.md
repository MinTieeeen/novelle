# Docker cho Novelle

Toàn bộ hạ tầng chạy trên máy cá nhân bằng Docker Compose (`novelle/docker-compose.yml`). Từ 12/2026 SQL Server **không còn dùng AWS RDS** nữa: mỗi thành viên tự chạy một SQL Server 2019 riêng trong container, rồi dựng schema và dữ liệu mock giống hệt nhau bằng script.

Mọi thông tin kết nối và secret nằm trong một file cấu hình chung là `novelle/.env` (mẫu: `novelle/.env.example`). Backend, các script `db-*`, compose và `category_lab` đều đọc file này.

## Các service

| Service | Image | Port trên máy | Dùng để |
|---|---|---|---|
| `sqlserver` | `novelle-sqlserver:2019`, build từ `docker/sqlserver/Dockerfile` | `127.0.0.1:14330` | SQL Server 2019 **Express** + Full-Text Search (cần cho tìm kiếm F2). Dữ liệu nằm trong volume `mssql-data` |
| `redis` | `redis/redis-stack:7.4.0-v3` | `6379`, `8001` (RedisInsight) | Redis có RediSearch + RedisJSON, AOF `everysec`. Dữ liệu nằm trong volume `redis-data` |
| `lab` (profile `lab`) | `novelle-lab:latest`, build từ `docker/lab/Dockerfile` | `127.0.0.1:8765` (`lab serve`) | Python 3.12 + uv + ODBC Driver 18 + `sqlcmd` + `redis-cli` để chạy `category_lab` |

Vì sao SQL Server dùng cổng **14330** chứ không phải 1433: máy Windows thường đã có sẵn SQLEXPRESS chiếm cổng 1433. Cổng chỉ mở trên `127.0.0.1`, nên máy khác trong mạng LAN không kết nối vào được.

Vì sao phải tự build image: image chính thức `mcr.microsoft.com/mssql/server:2019-latest` không kèm Full-Text Search, nên Dockerfile cài thêm gói `mssql-server-fts`. Edition Express được chọn để giống RDS trước đây (buffer pool tối đa khoảng 1,4 GB, 4 core), giúp các số đo của lab vẫn so sánh được với kết quả cũ.

## Lần đầu

```bash
cd novelle
cp .env.example .env          # rồi điền các secret (xem bảng dưới)
docker compose up -d          # build image SQL Server (vài phút, chỉ lần đầu) rồi chạy sqlserver + redis
docker compose ps             # đợi cả hai ở trạng thái "healthy" (SQL Server cần khoảng 20 giây)
```

Các key bắt buộc phải điền trong `novelle/.env`:

| Key | Ý nghĩa |
|---|---|
| `DB_ADMIN_PASSWORD` | Mật khẩu `sa`. Được gán khi container tạo volume **lần đầu**, đổi trong `.env` sau đó không có tác dụng |
| `MIGRATOR_PASSWORD`, `APP_PASSWORD`, `RO_PASSWORD` | Mật khẩu ba login `novelle_migrator`, `novelle_app`, `novelle_readonly` |
| `DEMO_PASSWORD` | Mật khẩu chung của các tài khoản demo do seed tạo |
| `GEMINI_API_KEY` | Chỉ cần cho `lab report` |

Các mật khẩu SQL phải có ít nhất 8 ký tự, gồm 3 trong 4 loại chữ hoa / chữ thường / số / ký tự đặc biệt, và không được chứa dấu `'`. Nếu `sa` không đạt yêu cầu này, container sẽ tắt ngay sau khi khởi động.

Sau đó dựng database rồi nạp dữ liệu mock, chạy từ `novelle/novelle_backend/`:

```powershell
.\scripts\db-setup.ps1        # database, 3 login, schema 01..07 (chạy lại được, không mất dữ liệu)
.\scripts\db-seed.ps1         # dữ liệu mock: ~200 user, 150 truyện, 3.454 chương (~20 giây)
```

Trên Git Bash hoặc Linux thì dùng `./scripts/db-setup.sh` và `./scripts/db-seed.sh`. Chi tiết xem [`novelle_backend/README.md`](../novelle_backend/README.md), mục 4.

## Kết nối vào SQL Server

| Từ đâu | Server | Ghi chú |
|---|---|---|
| Máy host (backend, `sqlcmd`, SSMS, Azure Data Studio) | `127.0.0.1,14330` | Đánh dấu "Trust server certificate" (`sqlcmd -C`) |
| Trong container `lab` | `sqlserver,1433` | Compose tự gán `DB_HOST=sqlserver`, `DB_PORT=1433` |

Trên Windows nên dùng `127.0.0.1` thay vì `localhost`, vì `sqlcmd` dùng ODBC Driver 17 không kết nối được vào container bằng tên `localhost`. Các script `db-*` đã tự đổi `localhost` sang `127.0.0.1`.

Ví dụ kiểm tra nhanh từ máy host:

```bash
sqlcmd -S 127.0.0.1,14330 -U novelle_readonly -P "<RO_PASSWORD>" -d NovelleDB -C -Q "SELECT @@VERSION"
```

RedisInsight: <http://localhost:8001>, thêm database `redis:6379` hoặc `localhost:6379`.

## Chạy lệnh trong image lab

```bash
docker compose --profile lab build                                # build image novelle-lab một lần
docker compose --profile lab run --rm lab bash                    # mở shell
docker compose --profile lab run --rm lab uv run lab check        # kiểm tra SQL Server, Redis, Gemini
docker compose --profile lab run --rm lab uv run pytest           # test của lab
```

Container mount cả thư mục `novelle/` vào `/workspace` và đứng ở `/workspace/category_lab`, nên code sửa trên Windows có hiệu lực ngay, không cần build lại. Mỗi lần khởi động, `uv sync` cài thư viện vào volume `/opt/venv`. Virtualenv Linux này tách riêng khỏi `.venv` trên Windows.

Biến môi trường container nhận được:

| Biến | Giá trị | Nguồn |
|---|---|---|
| `MIGRATOR_PASSWORD`, `GEMINI_API_KEY`, `LAB_*`, … | | `novelle/.env` (qua `env_file`) |
| `DB_HOST`, `DB_PORT` | `sqlserver`, `1433` | compose (ghi đè giá trị cho máy host trong `.env`) |
| `LAB_LOCAL_REDIS_HOST/PORT` | `redis` / `6379` | compose |
| `LAB_AWS_REDIS_HOST/PORT` | `host.docker.internal` / `16379` | compose. Chỉ dùng khi còn Redis trên EC2 và đã mở tunnel SSM trên máy host |

**Lưu ý với PowerShell 5.1:** khi truyền chuỗi cho `docker`, PowerShell xoá các dấu `"` nằm bên trong chuỗi `'...'`. Vì vậy lệnh dạng `sh -c '... "..." ...'` chỉ chạy đúng trong Git Bash hoặc WSL. Trong PowerShell, hãy mở shell trong container (`docker compose --profile lab run --rm lab bash`) rồi gõ lệnh ở đó. Trong Git Bash, đặt thêm `MSYS_NO_PATHCONV=1` để đường dẫn kiểu `/workspace` không bị đổi.

## Dừng, xoá và làm lại

```bash
docker compose stop               # dừng, giữ dữ liệu
docker compose down               # xoá container, giữ volume (dữ liệu SQL Server và Redis)
docker compose down -v            # xoá luôn volume: mất database, dữ liệu Redis, venv và cache uv
```

Muốn dựng lại database từ đầu: `docker compose down -v`, rồi `docker compose up -d`, sau đó chạy `db-setup` và `db-seed`. Nếu chỉ cần nạp lại dữ liệu mock thì dùng `.\scripts\db-seed.ps1 reset` rồi `.\scripts\db-seed.ps1`.

## Xử lý sự cố

| Hiện tượng | Nguyên nhân và cách xử lý |
|---|---|
| `docker compose up` báo `set DB_ADMIN_PASSWORD in novelle/.env` | Chưa điền mật khẩu `sa` trong `.env` |
| Container `sqlserver` tắt ngay sau khi chạy | Mật khẩu `sa` không đạt yêu cầu. Sửa `.env`, chạy `docker compose down -v` rồi `up -d` lại. Xem log bằng `docker compose logs sqlserver` |
| `Login failed for user 'sa'` | Mật khẩu `sa` đã được gán từ lần tạo volume đầu tiên. Dùng lại mật khẩu cũ, hoặc tạo lại volume bằng `down -v` (mất dữ liệu) |
| `sqlcmd` báo "actively refused" hoặc timeout | Container chưa `healthy`, hoặc đang dùng `localhost` thay vì `127.0.0.1` |
| Lệnh `docker` treo hoặc trả lỗi 500 | Docker Desktop chưa khởi động xong, đợi engine sẵn sàng rồi chạy lại |
| Cổng 14330 hoặc 6379 đã bị chiếm | Đổi `DB_PORT` hoặc `REDIS_PORT` trong `.env` |
