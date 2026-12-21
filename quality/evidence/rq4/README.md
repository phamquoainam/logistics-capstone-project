# RQ4 · Kết quả so sánh trên mạng đường tổng hợp

**OR-Tools cho quãng đường ngắn hơn khi tìm được tuyến hợp lệ, nhưng không tăng số lượt hợp lệ so với cách chọn điểm gần nhất.**
Trên chín bộ lịch và điểm TEST, hai phương pháp này cùng đạt 70/126 lượt (55,6%).
Thứ tự gốc đạt 56/126 (44,4%). Mỗi bộ được đo 14 lần trên cùng máy.
Đây là chín tình huống cố định, không phải 126 đơn hàng độc lập.

[SHA công bố trước phép đo](https://github.com/phamquoainam/logistics-capstone-project/pull/144#issuecomment-7865214336)
· [Nguồn 6489b291e và hướng dẫn tái lập](https://github.com/phamquoainam/logistics-capstone-project/tree/6489b291e791862b076b3bc81b09b6b02a6d009f/quality/benchmarks/rq4)
· [Đầu vào](../../datasets/rq4/) · [Máy đo và thời điểm](run.txt)
· [JVM 1](raw-1.csv) · [JVM 2](raw-2.csv) · [27 nhóm kết quả](summary.csv)

## Lịch tiêu chuẩn

Cả ba phương pháp đạt 14/14 ở từng cỡ. Quãng đường và thời gian lái xe tính
cả lượt về trạm, giữ nguyên giữa các lần lặp. Bảng ghi trung vị.
Hai cột cuối so OR-Tools với láng giềng gần nhất trên cùng bộ.

| Điểm | Gốc (km) | Gần nhất (km) | OR-Tools (km) | Giảm (km) | Giảm (%) |
|---:|---:|---:|---:|---:|---:|
| 10 | 23,643 | 13,582 | 11,244 | 2,338 | 17,2 |
| 25 | 47,981 | 20,574 | 17,090 | 3,484 | 16,9 |
| 50 | 95,643 | 30,198 | 24,542 | 5,656 | 18,7 |

| Điểm | Lái xe gốc (giây) | Gần nhất (giây) | OR-Tools (giây) | Tính OR-Tools (ms) | Nhỏ nhất – lớn nhất (ms) |
|---:|---:|---:|---:|---:|---:|
| 10 | 3.913 | 2.247 | 1.680 | 2,551 | 2,127 – 3,060 |
| 25 | 7.703 | 3.393 | 2.730 | 6,347 | 5,904 – 10,964 |
| 50 | 15.427 | 4.821 | 4.007 | 19,178 | 16,999 – 23,483 |

Chi phí tính tăng. Ở 50 điểm, láng giềng gần nhất mất trung vị 0,139 ms.
OR-Tools giảm 814 giây lái xe ước tính nhưng mất 19,178 ms để tính.

## Khi có lịch hẹn

![Quãng đường và số lượt hợp lệ của từng phương pháp](distance.svg)

- **Hẹn sớm, 10 điểm**. Thứ tự gốc trễ cả 14 lượt. Hai cách còn lại đều
  kịp hẹn và cho cùng quãng đường như ở lịch tiêu chuẩn của từng phương pháp.
- **Theo đợt, 10 điểm**. Cả ba đều hợp lệ. OR-Tools lái xe ít hơn cách chọn
  điểm gần nhất 567 giây, nhưng cả chuyến kéo dài 8.016 thay vì 6.962 giây do
  phải chờ. Tối thiểu hóa quãng đường chưa bảo đảm về trạm sớm nhất.
- **Hẹn sớm và theo đợt, 25 và 50 điểm**. Mỗi cách xếp đơn giản trễ cả 56 lượt.
  OR-Tools hết ngân sách tìm kiếm 2 giây cả 56 lượt. Không có cặp tuyến hợp lệ
  để so quãng đường. Không có lỗi thiếu đường hay trường hợp đã chứng minh vô nghiệm.

Ở 50 điểm, thời gian tính lớn nhất là 2.003,262 ms kể cả dựng mô hình và kiểm tra.
Chỉ 14/42 lượt OR-Tools trả tuyến hợp lệ ở cỡ này. Số đo tách riêng khâu tính,
chưa kiểm độ trễ đầu cuối hoặc đủ cơ sở kết luận NFR-P03 đạt.

## Kiểm chứng và giới hạn

Dijkstra độc lập đã kiểm 378 dòng, gồm 322 tuyến và 56 lần hết giờ.
Bộ kiểm từ chối ba bản sao thử có sai số mét, thiếu lượt hoặc trùng lượt.
CSV tổng hợp giữ trung vị và biên nhỏ nhất, lớn nhất của thời gian tính trên
mọi lượt, cùng quãng đường, thời gian lái và tổng thời gian trên các tuyến hợp lệ.

Một đồ thị TEST, một bộ điểm mỗi cỡ, một cấu hình tìm kiếm và một máy chưa đại diện
cho điều kiện đường thực tế. Thí nghiệm không lấy vị trí, không thay đổi tuyến hay
phân công vận hành. Kết quả chỉ hỗ trợ REQ-010-05, REQ-016-04/05 và phần RQ4.
RQ1–RQ3, AC-08 và M6-06 vẫn cần bằng chứng riêng.
