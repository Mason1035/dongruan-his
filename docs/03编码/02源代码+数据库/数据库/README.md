**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 数据库使用说明 |
| 日期 | 2026 年 12 月 30 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |
| 版本 | 4.1.0 |

<div style="break-after:page;page-break-after:always"></div>

# 数据库结构与导入

本目录的课程提交版附 `东软云医院管理系统-4.1.0.sql`，用于在独立空库重建表结构。脚本来自同版源代码中的 `his-outpatient/src/main/resources`，先执行 `schema.sql`，随后按顺序合入 23 个增量，最后一个版本为 4.1.3。仓库根目录保留逐项脚本。

## 在空库复核

1. 准备 MySQL 8，确认连接目标是本次练习专用的独立空库。选用 utf8mb4。以下示例中的 `his_course_410` 是已建好的空数据库，`course_builder` 为示例建表账号。
2. 在提交包的“数据库”目录执行下列命令，按提示输入本机授权账号的口令。命令适用于 macOS、Linux 或 Windows 命令提示符。也可在数据库客户端选中空库，按 UTF-8 打开文件并一次执行完整脚本。

```sh
mysql --default-character-set=utf8mb4 -u course_builder -p his_course_410 < 东软云医院管理系统-4.1.0.sql
```

3. 在同一个数据库里依次执行以下查询。在独立的 MySQL 8.0.31 空库复核时，得到 73 张业务表、526 个字段和 141 个索引。索引按表名和索引名去重，包含主键。

```sql
SELECT COUNT(*) AS table_count FROM information_schema.tables
 WHERE table_schema=DATABASE() AND table_type='BASE TABLE';
SELECT COUNT(*) AS column_count FROM information_schema.columns
 WHERE table_schema=DATABASE();
SELECT COUNT(DISTINCT table_name,index_name) AS index_count
 FROM information_schema.statistics WHERE table_schema=DATABASE();
```

## 运行与升级

该文件用于独立检查结构，未打包运行中的数据库或真实患者记录。无需用它启动本地 H2 课堂版。首次部署持久化服务应按部署手册使用单独空库及配套初始化脚本，两种建库方式选择其一。已有业务库按实际迁移进度增量升级，避免重复执行合并脚本。使用 Flyway 的库需另计迁移记录表。

## 源文件顺序

1. `schema.sql`
2. `db/migration/V2_1__sessions_inventory_templates.sql`
3. `db/migration/V2_1_1__shift_quotas.sql`
4. `db/migration/V2_1_2__directory_state.sql`
5. `db/migration/V3_0__booking.sql`
6. `db/migration/V3_0_1__card.sql`
7. `db/migration/V3_0_2__clinical.sql`
8. `db/migration/V3_0_3__supply.sql`
9. `db/migration/V3_0_4__reconciliation.sql`
10. `db/migration/V3_0_5__assistant.sql`
11. `db/migration/V3_0_6__patient_guides.sql`
12. `db/migration/V3_0_7__waitlist_message.sql`
13. `db/migration/V3_0_8__visit_intake.sql`
14. `db/migration/V4_0_1__nursing.sql`
15. `db/migration/V4_0_2__pharmacy.sql`
16. `db/migration/V4_0_3__clinical.sql`
17. `db/migration/V4_0_4__insights.sql`
18. `db/migration/V4_0_5__patient_services.sql`
19. `db/migration/V4_0_6__governance.sql`
20. `db/migration/V4_0_7__journey.sql`
21. `db/migration/V4_1_0__patient_identity.sql`
22. `db/migration/V4_1_1__phone_reset.sql`
23. `db/migration/V4_1_2__phone_devices.sql`
24. `db/migration/V4_1_3__patient_login.sql`
