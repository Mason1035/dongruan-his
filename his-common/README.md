**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 公共模块与数据映射 |
| 日期 | 2026 年 12 月 30 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |
| 版本 | 4.1.0 |

<div style="break-after:page;page-break-after:always"></div>

# 公共模块与数据映射

本版以就诊号、项目号和原交易号关联各岗位。建卡防重使用 patient_identity 的唯一摘要，手机号单独绑定。空库结构含 73 张业务表、526 个字段与 141 个索引，字段和关联见数据库设计工作簿。

一次挂号会产生就诊记录、号序和收费流水。先查[领域对象](src/main/java/cn/dongruan/his/common/Domain.java)中的字段，再按问题定位对应的 MyBatis 映射。

| 想核对的内容 | 从这里开始 |
| --- | --- |
| 同一次提交如何登记请求标识 | [SubmissionMapper](src/main/java/cn/dongruan/his/common/SubmissionMapper.java) |
| 就诊号与候诊队列如何关联 | [RegisterMapper](src/main/java/cn/dongruan/his/common/RegisterMapper.java) · [QueueMapper](src/main/java/cn/dongruan/his/common/QueueMapper.java) |
| 支付记录与收费流水有哪些字段 | [PaymentMapper](src/main/java/cn/dongruan/his/common/PaymentMapper.java) · [LedgerMapper](src/main/java/cn/dongruan/his/common/LedgerMapper.java) |
| 病历字段如何保存与读取 | [MedicalRecordMapper](src/main/java/cn/dongruan/his/common/MedicalRecordMapper.java) · [字段处理器](src/main/java/cn/dongruan/his/common/handlers/) |

[RestBean](src/main/java/cn/dongruan/his/common/RestBean.java) 的 `list` 字段也可以承载单个对象。对照[前端请求封装](../web/src/api.ts)时，先看具体接口的返回类型。
