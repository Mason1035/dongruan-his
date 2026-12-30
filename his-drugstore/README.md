**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 药房发药与批次库存 |
| 日期 | 2026 年 12 月 30 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |
| 版本 | 4.1.0 |

<div style="break-after:page;page-break-after:always"></div>

# 药房发药与批次库存

采购单由药房直接验收或取消。历史表 drug_purchase_review 不再参与新单处理。处方仍走审方、调配、复核和发药流程。验收核对批次、效期、实存与流水。

核对退药时，先找到原处方的出库流水，再看退回的数量落在哪个批次。药品总库存相同，也可能存在批次回补错误。

| 业务步骤 | 对照源码 |
| --- | --- |
| 审方、调配、复核与发药状态 | [门诊处方流程](../his-outpatient/src/main/java/cn/dongruan/his/RxWorkflow.java) |
| 选择可用批次，发药扣减或按原流水退回 | [Pharmacy](src/main/java/cn/dongruan/his/drugstore/Pharmacy.java) · [StockMapper](src/main/java/cn/dongruan/his/drugstore/StockMapper.java) |
| 采购收货与盘点 | [Supply](src/main/java/cn/dongruan/his/drugstore/Supply.java) · [SupplyMapper](src/main/java/cn/dongruan/his/drugstore/SupplyMapper.java) |

[处方流程测试](../his-outpatient/src/test/java/cn/dongruan/his/RxFlowTest.java) · [批次库存测试](../his-outpatient/src/test/java/cn/dongruan/his/StockroomTest.java) · [采购测试](../his-outpatient/src/test/java/cn/dongruan/his/SupplyFlowTest.java)
