**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 门诊接诊与费用结算 |
| 日期 | 2026 年 12 月 30 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |
| 版本 | 4.1.0 |

<div style="break-after:page;page-break-after:always"></div>

# 门诊接诊与费用结算

4.1.0 新增证件校验、手机号绑定和跨设备模拟找回。患者可用卡号、证件号或绑定手机号配合密码登录。云医助手支持批量知识导入，一般健康问题须按本次授权决定是否使用外部模型。

[DongruanApplication](src/main/java/cn/dongruan/his/DongruanApplication.java) 启动整个应用。读一次门诊流程时，可以沿着同一个就诊号跟踪下列服务。

| 环节 | 实现 | 对照测试 |
| --- | --- | --- |
| 预约与挂号 | [预约](src/main/java/cn/dongruan/his/AppointmentService.java) · [挂号](src/main/java/cn/dongruan/his/RegistrationService.java) | [预约测试](src/test/java/cn/dongruan/his/AppointmentTest.java) |
| 分诊与回诊 | [护理](src/main/java/cn/dongruan/his/NursingService.java) · [就诊](src/main/java/cn/dongruan/his/VisitService.java) | [护理交接测试](src/test/java/cn/dongruan/his/NursingFlowTest.java) |
| 接诊与医技 | [病历](src/main/java/cn/dongruan/his/ClinicalRecords.java) · [医技流程](src/main/java/cn/dongruan/his/ClinicalWorkflow.java) | [临床流程测试](src/test/java/cn/dongruan/his/ClinicalWorkflowTest.java) |
| 缴费与退款 | [收款](src/main/java/cn/dongruan/his/PaymentService.java) · [退款](src/main/java/cn/dongruan/his/RefundService.java) | [合并结算测试](src/test/java/cn/dongruan/his/CombinedCheckoutTest.java) |

处方的临床状态由 [RxWorkflow](src/main/java/cn/dongruan/his/RxWorkflow.java) 维护。药品出入库可继续查看[药房模块](../his-drugstore/)。
