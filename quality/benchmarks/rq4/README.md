# RQ4 · Thứ tự ghé điểm trên mạng đường TEST

[Phê duyệt DEC-17 và phần RQ4 của DEC-24](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7865074071)
áp dụng cho thí nghiệm cô lập. Câu hỏi là liệu phương án OR-Tools có rút ngắn đường
đi và giữ được lịch hẹn so với thứ tự ban đầu và láng giềng gần nhất hay không.

## Thiết kế cố định trước khi đo

- Dùng [đường và nhiệm vụ tổng hợp](../../datasets/rq4/) từ `dataset.mjs`, seed 20261219.
  Đồ thị 9 × 9 nút, đường một chiều hoặc hai chiều có chi phí riêng từng hướng.
  Độ dài mỗi cạnh từ 150 đến 550 m. Thời gian là số giây làm tròn lên ở vận tốc
  18–40 km/h cộng 0–15 giây. Không dùng tọa độ, dịch vụ bản đồ hoặc dữ liệu vận đơn.
- Chọn một bộ 10, một bộ 25 và một bộ 50 điểm khác nhau. Mỗi bộ giữ nguyên thứ tự,
  tải và thời gian phục vụ khi thay đổi lịch. Một xe rời nút 40 lúc 0, quay về trước
  hoặc đúng giây 28.800, sức chứa 4 × số điểm. Mỗi điểm mang 1–5 đơn vị và cần
  60–180 giây phục vụ. Cho phép chờ. Kiểm hạn lúc bắt đầu phục vụ, kể cả đúng hạn.
- `standard` mở suốt ca. `early` buộc điểm cuối danh sách bắt đầu trước hoặc đúng
  giây 1.800. `waves` đánh số từ 1, điểm chia 3 dư 2 mở từ giây 5.400, điểm chia
  hết cho 3 đóng lúc 9.000. Mọi điểm đều bắt buộc, tối đa 50 điểm ngoài trạm.
- Floyd–Warshall chọn đường ngắn nhất theo mét, phá hòa bằng giây trên cùng đường.
  Thiếu cạnh trực tiếp được phép đi vòng theo đường có thật trong đồ thị. Không có
  đường đi thì cấm cung. Nếu trạm không đi và về được, trả `MISSING_PATH`.
- `original` giữ thứ tự CSV. `nearest` chọn điểm chưa ghé gần nhất theo mét, phá hòa
  theo thứ tự CSV. Hai cách này không nhìn trước lịch, đều được kiểm lịch sau khi xếp.
  `ortools` dùng [RoutingModel và chiều thời gian](https://developers.google.com/optimization/routing/vrptw)
  cùng giới hạn tải. Mục tiêu duy nhất là tối thiểu tổng mét, dùng PATH_CHEAPEST_ARC
  rồi GREEDY_DESCENT, tối đa 2 giây tìm kiếm. Không bảo đảm tối ưu toàn cục.
- Hai JVM liên tiếp, mỗi JVM chạy hai vòng làm nóng và bảy vòng đo trên chín bộ.
  Xoay thứ tự ba phương pháp mỗi vòng và đảo chiều giữa hai JVM.
  `System.nanoTime` tính từ kiểm đầu vào từng phương pháp tới hết mô phỏng tuyến,
  gồm dựng và giải mô hình, trừ JNI khởi tạo, đọc đĩa, lập ma trận và xuất báo cáo.
  Đối chiếu ngưỡng 10 giây ở 50 điểm chỉ cho phần này của NFR-P03.

## Tái lập

Máy đo cố định Windows 11 x64 build 22631, i5-12450HX, 12 luồng logic,
Temurin 21.0.13+1, Node 24.13.0, PowerShell 7. Không chạy song song với emulator
hay bài tải khác. Cần JDK 21 trên PATH. Từ thư mục gốc, checkout đúng SHA nguồn
đã công bố trên PR #144. Chọn một thư mục kết quả chưa tồn tại ngoài cây mã.

```powershell
$runner = './quality/benchmarks/rq4/run.ps1'
& $runner -CheckOnly
$commit = git rev-parse HEAD  # đối chiếu với SHA công bố trước bước tiếp theo
& $runner -PublishedCommit $commit -OutputDirectory "$env:TEMP/rq4-results"
```

Script tải đúng năm JAR từ Maven Central nếu thiếu, kiểm SHA-256 trong
`lib.sha256` trước khi chạy. Có thể truyền `-Lib` trỏ đến bộ JAR đã tải.
OR-Tools Java và JNI Windows x64 dùng 9.14.6206. `-CheckOnly` tái tạo đầu vào
trong bộ nhớ, kiểm byte LF và kiểm đồ thị nhỏ có đáp án biết trước qua JNI.
Không chạy đo trong bước đó. Không cần DB, API, quyền ứng dụng hay Docker.

## Cách đọc

- `run.txt` lưu SHA, môi trường, cấu hình và giờ UTC. `raw-1.csv` và `raw-2.csv`
  lưu trạng thái và thứ tự ghé theo chỉ số CSV, không lặp trạm đầu/cuối.
  `drive_s` chỉ tính di chuyển. `elapsed_s` gồm cả chờ và phục vụ.
- `LATE` là tuyến trễ, không chứng minh bài toán vô nghiệm. Phân biệt
  `INFEASIBLE_CAPACITY`, `INFEASIBLE_WINDOW`, `ROUTING_INFEASIBLE` với
  `ROUTING_FAIL_TIMEOUT` (hết giờ mà chưa có lời giải). `ROUTING_FAIL` hoặc
  `ROUTING_NOT_SOLVED` chưa chứng minh vô nghiệm. Giữ trạng thái tìm kiếm dở
  nếu đã có tuyến ứng viên, kiểm lại tính hợp lệ như mọi tuyến khác.
- `report.mjs` dùng Dijkstra độc lập, kiểm mọi điểm, thứ tự baseline, tải, lịch,
  quãng đường và thời gian. Thiếu lượt, trùng lượt hoặc sai số liệu làm dừng xuất.
  `summary.csv` ghi trung vị, nhỏ nhất, lớn nhất. Thời gian tính và tỷ lệ hợp lệ
  dùng cả 14 lượt mỗi nhóm. Khoảng cách và thời gian tuyến chỉ dùng lượt hợp lệ.
  Ô trống là thiếu kết quả. `distance.svg` so sánh theo từng lịch và cỡ dữ liệu.
- Chỉ so sánh khoảng cách giữa các phương pháp có tuyến hợp lệ trên cùng bộ.
  Lặp trên một đồ thị đo độ ổn định trên máy này. Các lần lặp không phải các mẫu
  giao thông độc lập. Không suy ra mức tiết kiệm ngoài thực địa hoặc xác nhận
  tuyến vận hành, GPS, phân công, custody, AC-08 hay M6-06.
