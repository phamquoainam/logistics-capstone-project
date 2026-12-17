# Legacy Task mapping — S1–S8 và Task Directory

Giữ nguyên ID, owner và quan hệ S1–S8 bên dưới. Với M5–M6, đối chiếu [phân loại
v1.0 theo task và increment](README.md#release-v1) và [các ca liên portal](../portal/journeys.md).
Không suy phạm vi phát hành từ priority hay trạng thái legacy.

Mapping đối chiếu với ba Member assignments trên develop `bbfce11a41056a80d144f6b9915bb037b7fb8f1f`.
Đây là traceability phạm vi, không phải bảng trạng thái thứ hai hoặc xác nhận full DONE.
Giữ nguyên100 legacy Task IDs: Nam30, Hoàng35, Triết35. Các task mới có thể rộng hơn
một legacy ID; một ID có thể đóng góp nhiều consumer/output, không chuyển ownership nguồn.

Nguồn quản lý tiến độ chuyển sang [README](README.md) khi commit tích hợp được merge
hợp lệ vào develop theo chỉ thị Owner hiện tại và Lean Workflow đã có hiệu lực từ
[PR66](https://github.com/phamquoainam/logistics-capstone-project/pull/66).
Không cần reviewer/writer assignment, L1/L2/L3 hoặc chữ ký G7 mới để chuyển địa chỉ bảng.
Functional ownership được giữ: Nam Customer/Commercial/Finance/Claims; Hoàng Network/Ops/Platform;
Triết Dispatch/Courier/Mobile. Finance6task được đặt dưới03-nam; Triết vẫn cung cấp
collection/POD/operational facts theo contract, không tự ghi Finance ledger.

## Phạm vi Slice và dependency

| Slice cũ | Phạm vi task/output mới |
|---|---|
| S1 | CUS-01/03/04, MER-01/02, PRC-01/02, FIN-01, OPS-02/03, CUS-05.a/.b, IAM-01/02 |
| S2 | OPS-04/05/06, Orders reader CUS-03, CUS-05.c; genuine inventory/sort/seal |
| S3 | OPS-07/08/09.a, CUR-06 client qua Hoàng Trip/proof contract, CUS-05.d |
| S4 | DSP-01, CUR-01/02/03/04, OPS-09.b, CUS-05.e |
| S5 | CUS-06, DSP-02, CUR-05, OPS-10; Personal và Business Pickup hội tụ cùng custody engine |
| S6 | CUR-07, OPS-11, CUS-07, SUP-01/02; chưa có quyết định thì không fake compensation/payment |
| S7 | MER-03/04, PRC-01, FIN-01…06, SUP-02 theo supported payment/business contract |
| S8 | Nghiệm thu xuyên suốt **bốn journeys Personal/Business × Drop-off/Pickup**, privacy/finance/exception và actual integrated source; không đồng nhất S8 với P2/M6 |

P0/P1/P2 là thứ tự delivery; không loại Pickup hoặc tiêu chí bắt buộc của full S8.
P2 chỉ áp dụng khi có scope tương ứng; không bắt xây tính năng P2 chưa được chọn để
nghiệm thu scoped S1, cũng không gọi scoped S1 là full platform acceptance.
Legacy procedural signoff/reviewer text là lịch sử đã được Lean supersede;
runtime independence (Merchant self-approval denial), physical custody, genuine consumer
verification, DB/security/E2E vẫn bắt buộc. New task ADM-01 không đổi Admin Portal
module IDs ADM-01…ADM-23 hoặc chín menu cha.

## Từng legacy Task ID

Xem yêu cầu gốc trong Member file được link; source/contract/migration/test bindings
và gap hiện tại nằm ở mục7 của từng task mới. Trạng thái hiện tại chỉ nằm tại README.

| Legacy ID | Member source | Task Directory scope/output |
|---|---|---|
| <a id="a-s1-01"></a> `A-S1-01` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-01](README.md#cus-01), [CUS-03](README.md#cus-03), [CUS-04](README.md#cus-04), [PRC-02](README.md#prc-02) |
| <a id="a-s1-02"></a> `A-S1-02` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [MER-01](README.md#mer-01), [MER-02](README.md#mer-02) |
| <a id="a-s1-03"></a> `A-S1-03` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-03](README.md#cus-03), [FIN-01](README.md#fin-01) |
| <a id="a-s1-04"></a> `A-S1-04` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-03](README.md#cus-03), [OPS-03](README.md#ops-03), [CUS-05](README.md#cus-05) |
| <a id="a-s1-05"></a> `A-S1-05` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [MER-02](README.md#mer-02), [IAM-01](README.md#iam-01) |
| <a id="a-s1-06"></a> `A-S1-06` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-05](README.md#cus-05), [OPS-03](README.md#ops-03) |
| <a id="a-s2-01"></a> `A-S2-01` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-03](README.md#cus-03) |
| <a id="a-s2-02"></a> `A-S2-02` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-05](README.md#cus-05) |
| <a id="a-s3-01"></a> `A-S3-01` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-05](README.md#cus-05) |
| <a id="a-s3-02"></a> `A-S3-02` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [PRC-01](README.md#prc-01), [PRC-02](README.md#prc-02), [CUS-03](README.md#cus-03) |
| <a id="a-s4-01"></a> `A-S4-01` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-05](README.md#cus-05) |
| <a id="a-s4-02"></a> `A-S4-02` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-05](README.md#cus-05), [ADM-01](README.md#adm-01) |
| <a id="a-s5-01"></a> `A-S5-01` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-06](README.md#cus-06), [PRC-02](README.md#prc-02) |
| <a id="a-s5-02"></a> `A-S5-02` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-06](README.md#cus-06) |
| <a id="a-s5-03"></a> `A-S5-03` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-06](README.md#cus-06), [DSP-02](README.md#dsp-02) |
| <a id="a-s5-04"></a> `A-S5-04` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-06](README.md#cus-06) |
| <a id="a-s6-01"></a> `A-S6-01` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-07](README.md#cus-07), [CUS-05](README.md#cus-05) |
| <a id="a-s6-02"></a> `A-S6-02` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [SUP-01](README.md#sup-01), [SUP-02](README.md#sup-02) |
| <a id="a-s6-03"></a> `A-S6-03` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [SUP-02](README.md#sup-02) |
| <a id="a-s7-01"></a> `A-S7-01` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [MER-04](README.md#mer-04) |
| <a id="a-s7-02"></a> `A-S7-02` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [PRC-01](README.md#prc-01), [FIN-01](README.md#fin-01), [FIN-06](README.md#fin-06) |
| <a id="a-s7-03"></a> `A-S7-03` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [FIN-01](README.md#fin-01), [FIN-02](README.md#fin-02), [FIN-06](README.md#fin-06) |
| <a id="a-s7-04"></a> `A-S7-04` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [FIN-03](README.md#fin-03), [FIN-04](README.md#fin-04), [FIN-05](README.md#fin-05), [FIN-06](README.md#fin-06) |
| <a id="a-s7-05"></a> `A-S7-05` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [SUP-02](README.md#sup-02) |
| <a id="a-s7-06"></a> `A-S7-06` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [FIN-01](README.md#fin-01), [FIN-04](README.md#fin-04), [FIN-05](README.md#fin-05), [FIN-06](README.md#fin-06) |
| <a id="a-s8-01"></a> `A-S8-01` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-03](README.md#cus-03), [CUS-05](README.md#cus-05), [OPS-03](README.md#ops-03), [CUR-04](README.md#cur-04) |
| <a id="a-s8-02"></a> `A-S8-02` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [CUS-01](README.md#cus-01), [MER-02](README.md#mer-02), [PRC-02](README.md#prc-02), [CUS-03](README.md#cus-03), [CUS-06](README.md#cus-06), [MER-04](README.md#mer-04) |
| <a id="a-s8-03"></a> `A-S8-03` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [FIN-01](README.md#fin-01), [FIN-02](README.md#fin-02), [FIN-04](README.md#fin-04), [SUP-02](README.md#sup-02), [IAM-01](README.md#iam-01) |
| <a id="a-s8-04"></a> `A-S8-04` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [DEV-01](README.md#dev-01) |
| <a id="a-s8-05"></a> `A-S8-05` | [Nam](../implementation/v1-team/ArgoPost_V1_Member_01_Owner_Customer_Commercial.md) | [DEV-01](README.md#dev-01), [CUS-05](README.md#cus-05) |
| <a id="b-s1-01"></a> `B-S1-01` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-03](README.md#ops-03) |
| <a id="b-s1-02"></a> `B-S1-02` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-03](README.md#ops-03), [FIN-01](README.md#fin-01), [MER-02](README.md#mer-02) |
| <a id="b-s1-03"></a> `B-S1-03` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-02](README.md#ops-02), [OPS-03](README.md#ops-03) |
| <a id="b-s1-04"></a> `B-S1-04` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-03](README.md#ops-03), [IAM-02](README.md#iam-02) |
| <a id="b-s1-05"></a> `B-S1-05` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-02](README.md#ops-02), [CUS-03](README.md#cus-03) |
| <a id="b-s1-06"></a> `B-S1-06` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-02](README.md#ops-02), [MER-02](README.md#mer-02) |
| <a id="b-s1-07"></a> `B-S1-07` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-03](README.md#ops-03), [CUS-03](README.md#cus-03), [CUS-05](README.md#cus-05) |
| <a id="b-s2-01"></a> `B-S2-01` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-04](README.md#ops-04) |
| <a id="b-s2-02"></a> `B-S2-02` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-05](README.md#ops-05), [OPS-01](README.md#ops-01) |
| <a id="b-s2-03"></a> `B-S2-03` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-06](README.md#ops-06) |
| <a id="b-s2-04"></a> `B-S2-04` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-06](README.md#ops-06), [OPS-02](README.md#ops-02) |
| <a id="b-s2-05"></a> `B-S2-05` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-04](README.md#ops-04), [OPS-05](README.md#ops-05), [OPS-06](README.md#ops-06) |
| <a id="b-s2-06"></a> `B-S2-06` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-04](README.md#ops-04), [OPS-05](README.md#ops-05), [OPS-06](README.md#ops-06), [IAM-02](README.md#iam-02) |
| <a id="b-s3-01"></a> `B-S3-01` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-07](README.md#ops-07), [CUR-06](README.md#cur-06) |
| <a id="b-s3-02"></a> `B-S3-02` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-07](README.md#ops-07), [CUR-06](README.md#cur-06), [CUS-05](README.md#cus-05) |
| <a id="b-s3-03"></a> `B-S3-03` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-08](README.md#ops-08) |
| <a id="b-s3-04"></a> `B-S3-04` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-08](README.md#ops-08), [OPS-02](README.md#ops-02) |
| <a id="b-s3-05"></a> `B-S3-05` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-09](README.md#ops-09), [DSP-01](README.md#dsp-01) |
| <a id="b-s3-06"></a> `B-S3-06` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-07](README.md#ops-07), [OPS-08](README.md#ops-08), [OPS-02](README.md#ops-02) |
| <a id="b-s4-01"></a> `B-S4-01` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-09](README.md#ops-09) |
| <a id="b-s4-02"></a> `B-S4-02` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-09](README.md#ops-09), [CUR-03](README.md#cur-03) |
| <a id="b-s4-03"></a> `B-S4-03` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-09](README.md#ops-09), [CUR-03](README.md#cur-03), [IAM-02](README.md#iam-02) |
| <a id="b-s5-01"></a> `B-S5-01` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-10](README.md#ops-10), [CUR-05](README.md#cur-05) |
| <a id="b-s5-02"></a> `B-S5-02` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-10](README.md#ops-10), [OPS-02](README.md#ops-02) |
| <a id="b-s5-03"></a> `B-S5-03` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-10](README.md#ops-10), [CUR-05](README.md#cur-05) |
| <a id="b-s6-01"></a> `B-S6-01` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-11](README.md#ops-11), [OPS-08](README.md#ops-08) |
| <a id="b-s6-02"></a> `B-S6-02` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-11](README.md#ops-11), [CUR-07](README.md#cur-07) |
| <a id="b-s6-03"></a> `B-S6-03` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-11](README.md#ops-11), [OPS-02](README.md#ops-02) |
| <a id="b-s6-04"></a> `B-S6-04` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [SUP-02](README.md#sup-02), [OPS-11](README.md#ops-11) |
| <a id="b-s7-01"></a> `B-S7-01` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-02](README.md#ops-02), [CUS-05](README.md#cus-05), [FIN-01](README.md#fin-01) |
| <a id="b-s7-02"></a> `B-S7-02` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-02](README.md#ops-02), [FIN-01](README.md#fin-01), [SUP-02](README.md#sup-02) |
| <a id="b-s8-01"></a> `B-S8-01` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-03](README.md#ops-03), [OPS-04](README.md#ops-04), [OPS-05](README.md#ops-05), [OPS-06](README.md#ops-06), [OPS-07](README.md#ops-07), [OPS-08](README.md#ops-08), [OPS-09](README.md#ops-09), [OPS-10](README.md#ops-10) |
| <a id="b-s8-02"></a> `B-S8-02` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [OPS-02](README.md#ops-02), [OPS-08](README.md#ops-08), [OPS-11](README.md#ops-11) |
| <a id="b-s8-03"></a> `B-S8-03` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [DEV-01](README.md#dev-01), [IAM-01](README.md#iam-01), [OPS-02](README.md#ops-02) |
| <a id="b-s8-04"></a> `B-S8-04` | [Hoàng](../implementation/v1-team/ArgoPost_V1_Member_02_Carrier_Network_Custody.md) | [DEV-01](README.md#dev-01) |
| <a id="c-s1-01"></a> `C-S1-01` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-01](README.md#cur-01), [DSP-01](README.md#dsp-01), [IAM-01](README.md#iam-01), [IAM-02](README.md#iam-02) |
| <a id="c-s1-02"></a> `C-S1-02` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-01](README.md#cur-01), [CUR-02](README.md#cur-02), [CUR-04](README.md#cur-04), [CUR-08](README.md#cur-08) |
| <a id="c-s1-03"></a> `C-S1-03` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-01](README.md#cur-01), [CUR-02](README.md#cur-02) |
| <a id="c-s2-01"></a> `C-S2-01` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [DSP-01](README.md#dsp-01), [OPS-09](README.md#ops-09) |
| <a id="c-s2-02"></a> `C-S2-02` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [DSP-01](README.md#dsp-01) |
| <a id="c-s3-01"></a> `C-S3-01` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-03](README.md#cur-03), [OPS-09](README.md#ops-09) |
| <a id="c-s3-02"></a> `C-S3-02` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-03](README.md#cur-03), [OPS-09](README.md#ops-09) |
| <a id="c-s4-01"></a> `C-S4-01` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [DSP-01](README.md#dsp-01) |
| <a id="c-s4-02"></a> `C-S4-02` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [DSP-01](README.md#dsp-01) |
| <a id="c-s4-03"></a> `C-S4-03` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-01](README.md#cur-01) |
| <a id="c-s4-04"></a> `C-S4-04` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-03](README.md#cur-03) |
| <a id="c-s4-05"></a> `C-S4-05` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-04](README.md#cur-04) |
| <a id="c-s4-06"></a> `C-S4-06` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-04](README.md#cur-04), [CUR-02](README.md#cur-02) |
| <a id="c-s4-07"></a> `C-S4-07` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-04](README.md#cur-04), [CUS-05](README.md#cus-05) |
| <a id="c-s4-08"></a> `C-S4-08` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-07](README.md#cur-07) |
| <a id="c-s4-09"></a> `C-S4-09` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-01](README.md#cur-01), [CUR-03](README.md#cur-03), [CUR-04](README.md#cur-04) |
| <a id="c-s5-01"></a> `C-S5-01` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [DSP-02](README.md#dsp-02), [CUS-06](README.md#cus-06) |
| <a id="c-s5-02"></a> `C-S5-02` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [DSP-02](README.md#dsp-02) |
| <a id="c-s5-03"></a> `C-S5-03` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-05](README.md#cur-05), [CUR-01](README.md#cur-01) |
| <a id="c-s5-04"></a> `C-S5-04` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-05](README.md#cur-05), [CUR-02](README.md#cur-02) |
| <a id="c-s5-05"></a> `C-S5-05` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-05](README.md#cur-05), [OPS-10](README.md#ops-10) |
| <a id="c-s5-06"></a> `C-S5-06` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-05](README.md#cur-05), [DSP-02](README.md#dsp-02) |
| <a id="c-s5-07"></a> `C-S5-07` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-05](README.md#cur-05), [CUS-06](README.md#cus-06), [OPS-10](README.md#ops-10) |
| <a id="c-s6-01"></a> `C-S6-01` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-07](README.md#cur-07) |
| <a id="c-s6-02"></a> `C-S6-02` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-07](README.md#cur-07) |
| <a id="c-s6-03"></a> `C-S6-03` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-07](README.md#cur-07), [OPS-11](README.md#ops-11) |
| <a id="c-s6-04"></a> `C-S6-04` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-07](README.md#cur-07), [DSP-01](README.md#dsp-01) |
| <a id="c-s6-05"></a> `C-S6-05` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-02](README.md#cur-02), [SUP-02](README.md#sup-02) |
| <a id="c-s7-01"></a> `C-S7-01` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-02](README.md#cur-02), [CUR-04](README.md#cur-04), [FIN-01](README.md#fin-01), [SUP-02](README.md#sup-02) |
| <a id="c-s7-02"></a> `C-S7-02` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [FIN-02](README.md#fin-02), [FIN-03](README.md#fin-03) |
| <a id="c-s8-01"></a> `C-S8-01` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-03](README.md#cur-03), [CUR-04](README.md#cur-04) |
| <a id="c-s8-02"></a> `C-S8-02` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-05](README.md#cur-05), [OPS-10](README.md#ops-10), [CUS-06](README.md#cus-06) |
| <a id="c-s8-03"></a> `C-S8-03` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-04](README.md#cur-04), [CUS-05](README.md#cus-05), [OPS-09](README.md#ops-09) |
| <a id="c-s8-04"></a> `C-S8-04` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [CUR-07](README.md#cur-07), [CUR-08](README.md#cur-08), [IAM-01](README.md#iam-01) |
| <a id="c-s8-05"></a> `C-S8-05` | [Triết](../implementation/v1-team/ArgoPost_V1_Member_03_Dispatch_Courier_Delivery.md) | [DEV-01](README.md#dev-01) |

## Source/evidence được reuse và giới hạn

- Integrated baselinebbfce11 có tree bằng exact PR69 HEADcd1319f và actual CIcheckoutc5e2dc75.
  [PR69](https://github.com/phamquoainam/logistics-capstone-project/pull/69),
  [Backend run46594183497](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46594183497),
  [Compose run46594183607](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46594183607):
  1444PG18PASS/5allowed skips, Customer20/20PASS, Architecture/H2/Compose PASS.
- Actual developbbfce11 postmerge [Backend46601276452](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46601276452) và [Compose46601276441](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46601276441) đều SUCCESS tại lần xác minh01/12. DEV-01.a chỉ DONE cho scoped foundation output, không cho ba máy hoặc Courier/Mobile chưa có.
- S1 Personal/Business Drop-off → Station → AT_STATION, PDF/barcode, privacy/history guards
  là source/test evidence hợp lệ theo scope; không cần xây lại. Không biến evidence này
  thành Courier/POD/Pickup/S2/S3 full acceptance hoặc full DONE của task rộng hơn.
- [PR60](https://github.com/phamquoainam/logistics-capstone-project/pull/60) Spec013/NER,
  [PR68](https://github.com/phamquoainam/logistics-capstone-project/pull/68) Courier handoff
  còn OPEN tại audit; contract proposal không phải integrated producer. Không suy ra
  transport issuer/proof/key lifecycle hoặc Courier authority từ mapping.
- [PR57](https://github.com/phamquoainam/logistics-capstone-project/pull/57)/
  [PR58](https://github.com/phamquoainam/logistics-capstone-project/pull/58) multi-row còn OPEN
  tại audit; reuse importer đã có, không ghi acceptance của branch chưa integrated là develop PASS.
- Các task mới không có legacy ID trực tiếp (ví dụ Enterprise, Partner) là phạm vi canonical
  spec được dẫn tại task; không invent legacy DONE, không tự coi target proposal là contract đã có.
