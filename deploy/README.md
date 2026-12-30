**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 单机部署与升级手册 |
| 日期 | 2026 年 12 月 30 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |
| 版本 | 4.1.0 |

<div style="break-after:page;page-break-after:always"></div>

# 单机部署与升级手册

[初始化脚本](prepare.sh) · [域名与 IP 证书续期](HTTPS.md) · [Nginx 配置](dongruan-his.nginx.conf) · [只读检查](check.sh) · [数据库备份](backup.sh)

何睿负责服务器部署、数据库升级、证书与备份。何宇轩复核版本及权限，邸鑫业组织部署后的回归测试。

本文面向使用 systemd 的单台 Linux 演示服务器，示例按 Debian 或 Ubuntu 常见目录编写。使用 JDK 17、MySQL 8.0、Nginx、OpenSSL 和 curl。一个 JAR 同时提供网页与接口，服务器无需安装 Node、Maven 或 Docker。

**展示范围**　只录入虚构信息。服务器使用独立的 MySQL 数据库、岗位密码和域名。请勿转发本机内存版、使用真实患者数据或共用学校的原始业务库。以下操作由服务器管理员在目标机器上执行。尚未取得域名和证书时，先完成本机检查，通过 SSH 隧道预览。

## 1　核对环境

上传完整交付包里的「东软云医疗-4.1.0」文件夹，放在网站目录以外。下文从该目录的 `deploy` 子目录执行。只上传运行目录即可，不要上传源码依赖缓存或本地配置。

```sh
cd deploy
/usr/bin/java -version
mysql --version
nginx -v
openssl version
test -f ../dongruan-his.jar
```

确认 `/usr/bin/java` 为 Java 17。若服务器有多版 Java，直接在服务文件中指定 Java 17 可执行文件的绝对路径。确认 MySQL 已在本机 3306 可用，应用的 8092 端口可用。MySQL 请使用 8.0，初始化脚本使用 `utf8mb4_0900_ai_ci` 和 InnoDB。服务模板把 Java 堆上限设为 512 MB，请为数据库、系统和 Java 进程额外预留内存。

## 2　创建专用库和随机口令

先核对目标库 `dongruan_his`、数据库账号 `dongruan@127.0.0.1`、系统账号 `dongruan-his` 和本文各安装路径未被其他服务使用。已有安装请直接看升级部分。生成脚本仅创建本地文件，发现已有 `private` 会停止，不会改动数据库。

```sh
bash prepare.sh
```

`private/server.env` 保存服务器变量，`private/initialize.sql` 含临时建库授权语句和 73 张表的结构。两个文件均含口令，请勿放到网站、聊天、版本库或答辩材料中。

**想在服务器上显示完整示例图表**，在第一次启动应用前编辑 `private/server.env`，把 `HIS_SAMPLE=false` 改为 `HIS_SAMPLE=true`。只在专门的演示库上使用。初次运行会写入 28 天虚构交易，日期以初次运行日为基准。之后会保留数据，不会每天自动补造记录，可用总览日期选择器查看初始化当天。默认值为 false，只初始化字典、医生和零库存。此时开立处方前先到「药房管理 → 药库管理 → 入库」补充模拟库存。

**患者密码登录**　输入卡号、登记的身份证号或已绑定手机号，均核对原卡密码。身份证和手机号通过已有摘要匹配，使用 HTTPS 或本机实训入口。没有登记证件或手机号的卡仍可用卡号登录。换绑、解绑后旧号码立即失效。不要更换已部署的身份摘要密钥。

**窗口核验**　挂号员或管理员当面核对虚构姓名、证件和选填的模拟手机号后签发建卡核验码。已有卡的绑号、换绑与密码重置由管理员核对卡号、姓名及手机号后分别签发。请将核验码当面交给就诊人，完成交接后立即隐藏。8 位核验码仅限本次办理，5 分钟内使用一次，连续输错 5 次失效。重新签发至少间隔 30 秒。重签后旧码失效。服务重启会清空未使用的码，当前设计适用于单实例。

**模拟手机号**　仅在本机实训或启用 HIS_SAMPLE 的 HTTPS 教学站开放。手机号仅保存用途隔离的摘要和脱敏提示，复用 HIS_IDENTITY_KEY。在任意设备用已绑定的号码和窗口签发的重置核验码设密，再用新密码登录。患者端不展示核验码，系统不发送短信。仅供虚构数据演示。

**公网入口**　按照 [HTTPS 部署和续期](HTTPS.md) 配置跳转与 HSTS，应用端口只监听回环地址，代理必须覆盖转发协议头。域名与 IP 分别执行 `bash check.sh https://你的入口`，核对页面和接口响应。

新装时，`prepare.sh` 会生成独立的 `HIS_IDENTITY_KEY`。从 4.0 升级时，先备份受限环境文件，确认没有此变量后，再用 `openssl rand -hex 32` 生成强随机值，写入服务器环境文件并限制访问。新建卡使用该密钥计算 HMAC-SHA256，用于防重和登录匹配，只存摘要。缺失或格式错误会停用新建卡。数据库和密钥须分别安全备份，恢复时配套使用。切勿覆盖已有值，历史卡没有摘要，无法追溯比对。

`HIS_RAG_MASTER_KEY` 由准备脚本随机生成，须在数据库之外单独备份。无需预填 DeepSeek 密钥，ROOT 可在后台保存。仍可通过 `DEEPSEEK_API_KEY` 指定服务器预置密钥。无论哪种来源，都要在后台明确启用后才允许整理。请保留 `SPRING_PROFILES_ACTIVE=mysql` 和 `HIS_INIT_MODE=never`。模板关闭了角色快捷体验，开启样例数据不会开放免密登录。

```sh
mysql -u root -p --default-character-set=utf8mb4 < private/initialize.sql
mysql -u root -p -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='dongruan_his'"
```

若数据库采用系统账号认证，可用有建库授权的管理账号执行上述导入。应看到 73 张表。若中途出错，先核实已经创建的对象，避免反复导入。脚本不会删除或清空既有库。应用账号具备本库 SELECT、INSERT 和 UPDATE 权限，另有 family_grant、hospital_setting、login_session、demo_phone、visit_card_pass、visit_note_draft、rx_favorite 七张表的 DELETE 权限。

## 3　安装并启动

只在全新安装时使用本节命令。若数据库服务启动较慢，等待 MySQL 就绪后再启动应用。

```sh
sudo useradd --system --user-group --no-create-home --shell /usr/sbin/nologin dongruan-his
sudo install -d -m 755 /opt/dongruan-his
sudo install -d -m 700 /etc/dongruan-his
sudo install -m 600 private/server.env /etc/dongruan-his/server.env
sudo install -m 644 ../dongruan-his.jar /opt/dongruan-his/dongruan-his.jar
sudo install -m 644 dongruan-his.service /etc/systemd/system/dongruan-his.service
sudo systemctl daemon-reload
sudo systemctl enable --now dongruan-his
sudo systemctl status dongruan-his --no-pager
```

待应用完成首次初始化后执行检查。它核对 4.1.0 版本、服务模式、三端页面、大屏公开字段、工作台与业务接口的匿名访问限制，并检查 MySQL 环境已关闭 OpenAPI 文档，不建立会话，不改动业务数据。

```sh
bash check.sh
```

无域名时，可从自己的电脑建立隧道。将登录名和主机名替换成实际值。在个人电脑上打开 [隧道预览](http://127.0.0.1:18092/)，关闭 SSH 会话后隧道失效。

```sh
ssh -N -L 127.0.0.1:18092:127.0.0.1:8092 user@your-server
```

## 4　配置 HTTPS 展示地址

首次申请证书或需要同时保留公网 IP 时，先看[域名与公网 IP 的 HTTPS 部署和续期](HTTPS.md)。以下步骤适用于已有证书、已满足当地上线要求的站点。

将域名解析到服务器，先准备好该域名的证书和私钥。在 `dongruan-his.nginx.conf` 中替换所有 `demo.example.org` 并核对两条证书路径。配置需要放在 Nginx 的 `http` 上下文内，示例采用独立域名根路径。检查没有同名站点或冲突的限流区。模板把 HTTP 跳转至 HTTPS，代理到本机 8092，限制登录频率并封锁快捷体验路径。

```sh
sudo install -m 644 dongruan-his.nginx.conf /etc/nginx/conf.d/dongruan-his.conf
sudo nginx -t && sudo systemctl reload nginx
bash check.sh https://你的域名
```

对外只开放需要的 Web 端口和受控的运维入口。MySQL 3306 与 Java 8092 均无需向公网开放。请先在本机和外部网络分别检查 HTTPS 首页。若采用其他反向代理或 CDN，应单独核对客户端 IP 传递、限流和 HTTPS 配置。示例假设 Nginx 是直接面向浏览器的唯一代理。

## 5　登录与验收

初始化凭据位于服务器的 `/etc/dongruan-his/server.env`，请在有权限的终端管理。首次初始化时工号写入数据库，后续修改文件中的初始密码不会改写已存在的工号。无环境变量的非管理员初始工号会被略过。未绑定启用工号的医生不能放号。

| 入口 | 工号 | 初始口令变量 |
| --- | --- | --- |
| /admin | ROOT、M001 | HIS_ADMIN_PASSWORD、HIS_M001_PASSWORD |
| /workbench | R001、N001、D001 至 D008 | HIS_R001_PASSWORD、HIS_N001_PASSWORD、HIS_D001_PASSWORD 至 HIS_D008_PASSWORD |
| /workbench | C001、C002、L001、T001、P001 | HIS_C001_PASSWORD、HIS_C002_PASSWORD、HIS_L001_PASSWORD、HIS_T001_PASSWORD、HIS_P001_PASSWORD |
| /patient | 身份证号、已绑定手机号或就诊卡号 | 自助建卡设置密码或初诊建卡领取八位取卡码 |

初始工号密码至少 14 个字符，UTF-8 编码最长 72 字节，勿留首尾空格。请用生成的随机口令。演示完成后按服务器的凭据管理方式移走临时上传目录中的两个私密文件。

1. 打开根路径和三个入口，检查 `/api/hello` 的 `list.demo` 为 false。无自动登录或免密切岗。MySQL 模式使用实际工号完成[演示流程](../演示指南.md)，不要使用本机内置密码。若关闭样例，现场号按北京时间 07:30–17:30 开放。
2. 管理端用 ROOT 进入就诊追踪，用 M001 验证只能看运营汇总和允许的配置。医护端用 R001 核对退号、日结和病历隔离。用患者、两名医生分别验证当前卡和医生归属。
3. 候诊屏为 `/#/screen`。检查报到和叫号后能及时刷新。反向代理应转发 `X-Portal`、`X-Session` 与 Cookie，`/api/screen/events` 使用事件流，避免响应缓冲。
4. 有可达的 HTTPS 地址后才做跨设备扫码。打开模拟付款页，核对金额、渠道、订单尾号和状态。二维码为短时付款凭证，请勿公开。不要转发本机回环地址。
5. 待当前演示的支付均完成、窗口取卡码已领取后，安排测试实例重启。重登核对就诊、收退款、账号与库存。使用 MySQL 时，应用重启后仍会在原 90 分钟有效期内校验登录会话，账号停用、重设或撤销授权仍会使对应凭据失效。授权邀请码、暂未领取的取卡码和待付链接只保留在进程内。重启会取消仍在等待支付的模拟订单。

## 6　升级已有独立测试库

新安装跳过本节。仅适用本工程的旧版 MySQL 库。建议先在独立副本验证。已有 1.1 库从 15 张表起，2.0 增加账号、授权、配置、预约、合并支付和医嘱附页等表。不要将新的 `initialize.sql` 用于已有库。

**备份与核对**　确认实际数据库名、应用账号、授权来源和时区。先暂停新收款，在旧系统完成或取消所有待付款单，领完临时取卡码，再停服。备份原有 JAR、环境文件和数据库，并验证备份能在独立库恢复。下列示例使用默认库名。

```sh
umask 077
backup="$(mktemp -d "$HOME/dongruan-backup.XXXXXXXX")"
sudo systemctl stop dongruan-his
sudo cp /opt/dongruan-his/dongruan-his.jar /etc/dongruan-his/server.env "$backup/"
mysqldump -u root -p --single-transaction --no-tablespaces --set-gtid-purged=OFF dongruan_his > "$backup/dongruan_his.sql"
test -s "$backup/dongruan_his.sql"
mysql -u root -p dongruan_his -e "SELECT COUNT(*) FROM register; SELECT COUNT(*),SUM(amount) FROM expense_records;"
```

2.0 及后续库还要记录成功流水的笔数及净额。先执行 `SELECT COUNT(*),SUM(amount) FROM expense_records WHERE pay_state='SUCCESS';`。

**先确认版本**　已有 2.0、2.1 或 3.0 系列业务库直接进入下方 Flyway 步骤。1.0 用户先检查药品编码无重复，确认 expense_records 尚无 trade_no、medical_record 尚无 confirmed_at，再单次运行 [1.1 迁移](upgrade-1.1.mysql.sql)。只有 1.1 库需要运行以下 [2.0 迁移](upgrade-2.0.mysql.sql)。MySQL DDL 会隐式提交，任何一步出错都应停下检查。

```sh
mysql -u root -p --default-character-set=utf8mb4 dongruan_his < upgrade-2.0.mysql.sql
```

**离线升级至数据迁移 4.1.4**　从运行目录的 `deploy` 子目录用 Bash 执行。准备只对目标库拥有迁移权限的账号，能查询、建表、建索引、读写迁移记录和回填批次。口令由终端输入，子进程结束后不留在应用环境里。常规服务启动时不执行 Flyway。升级工具会先核对 2.0 的 25 张基础表和待付订单，按 2.0 基线登记并应用尚未执行的版本。2.1 增加登录、药品批次、批次流水和临床模板，2.1.1 记录分时限额与现场号归属，2.1.2 记录目录停用和恢复。3.0 至 3.0.4 依次增加候补和改约、就诊码、临床流程、采购与交班。3.0.5 增加助手配置与知识文档。3.0.6 增加 48 篇患者服务说明，3.0.7 澄清候补名额的付款时限。3.0.6 和 3.0.7 只更新知识数据。3.0.8 新建诊前自述表。4.0.1 至 4.0.7 追加分诊、处方、医技、知识修订、患者服务、系统治理等表与患者指引。4.1.0 追加证件防重表。4.1.1 清除旧找回凭据摘要和更新原版患者指引。4.1.2 清空废弃的设备摘要，保留原手机号绑定。4.1.3 更新两条未编辑的内置登录指引。4.1.4 将仍为原文的建卡和找回说明更新为窗口核验流程。无需手工重复执行版本 SQL。请先用副本验证。已有账号库请另用系统管理入口检查 C002 等复核工号是否在用，确保检查至少有两名独立操作员。

```bash
(
  set -e
  export HIS_DB_NAME=dongruan_his HIS_DB_HOST=127.0.0.1 HIS_DB_PORT=3306
  read -r -p '迁移账号 ' HIS_MIGRATION_USER
  read -r -s -p '迁移口令 ' HIS_MIGRATION_PASSWORD
  printf '\n'
  export HIS_MIGRATION_USER HIS_MIGRATION_PASSWORD
  java -jar ../dongruan-his.jar --migrate
)
```

**恢复运行权限并复核**　迁移成功后再执行下列命令。按实际来源地址替换账号，业务账号仍只在本库拥有 SELECT、INSERT、UPDATE，另补下述七张表的 DELETE。核对迁移记录全部成功。业务表 73 张，Flyway 另建 1 张版本表。用同一条件比较迁移前后的成功笔数及净额，包括负数退款。最后一条查询应无差异行。旧库存按原有效期转入 INITIAL 批次。

```sh
mysql -u root -p dongruan_his <<'SQL'
GRANT DELETE ON dongruan_his.family_grant TO 'dongruan'@'127.0.0.1';
GRANT DELETE ON dongruan_his.hospital_setting TO 'dongruan'@'127.0.0.1';
GRANT DELETE ON dongruan_his.login_session TO 'dongruan'@'127.0.0.1';
GRANT DELETE ON dongruan_his.demo_phone TO 'dongruan'@'127.0.0.1';
GRANT DELETE ON dongruan_his.visit_card_pass TO 'dongruan'@'127.0.0.1';
GRANT DELETE ON dongruan_his.visit_note_draft TO 'dongruan'@'127.0.0.1';
GRANT DELETE ON dongruan_his.rx_favorite TO 'dongruan'@'127.0.0.1';
SELECT version,success FROM flyway_schema_history ORDER BY installed_rank;
SELECT COUNT(*) FROM register;
SELECT COUNT(*),SUM(amount) FROM expense_records WHERE pay_state='SUCCESS';
SELECT i.drug_id,i.quantity,COALESCE(SUM(b.quantity),0) AS batch_total
FROM drug_inventory i LEFT JOIN drug_batch b ON b.drug_id=i.drug_id
GROUP BY i.drug_id,i.quantity HAVING i.quantity<>batch_total;
SQL
```

1.1 的未来候诊号会转为待报到的 LEGACY 预约，保留原挂号费，按原就诊日办理，不虚构具体时段。旧系统中实际收款与药品数据保持不变。

**升级账号与应用**　保留原数据库连接、端口和服务环境变量。将上节所有独立工号的口令写入受保护的环境文件，旧版按角色命名的 DOCTOR、REG 等变量不会初始化对应工号。可以在空目录副本中执行 prepare.sh，单独取出 `HIS_ADMIN_PASSWORD` 与各工号的密码变量。不要覆盖原数据库连接或导入新库初始化文件。确认 `HIS_INIT_MODE=never`，并保持原有 `HIS_SAMPLE` 设置。

```sh
sudo install -m 644 ../dongruan-his.jar /opt/dongruan-his/next.jar
sudo mv /opt/dongruan-his/next.jar /opt/dongruan-his/dongruan-his.jar
sudo systemctl start dongruan-his
sudo systemctl status dongruan-his --no-pager
bash check.sh
```

升级后用原就诊卡核对预约与收费，再用新工号复核权限。失败时保持停服，将备份恢复到独立空库并核对，切回与恢复库匹配的原应用和环境文件。

### 6.1　升级现有 3.0.2 教学库

先确定实际迁移版本。应用版本 3.0.2 最多对应 3.0.8 数据库，不能只看应用版本。核对是否存在诊前自述表。旧版未用 Flyway 的站点应先在副本演练基线登记，或从已经核实的手工版本继续顺序执行增量 SQL。两种方式任选其一。禁止在业务库重跑新装脚本。

| 迁移 | 变更和检查 |
| --- | --- |
| 4.0.1 | 分诊、护理交接和原号回诊，原挂号表记录保持不变。 |
| 4.0.2 | 处方状态、关联重开、调价与药房业务。核对库存、预留及收费总额。 |
| 4.0.3 | 结构化病历、补记、设备时段、医技交接和随访。核对默认设备没有重复。 |
| 4.0.4 | 知识版本及使用反馈。核对已有条目修订记录。 |
| 4.0.5 | 医生资料、患者常看医生与服务评价。 |
| 4.0.6 | 授权限制、站点参数及通知记录。 |
| 4.0.7 | 患者指引增量。保留已手动修改和下架条目，实际发布数以站点为准。 |
| 4.1.0 | `patient_identity` 仅保存新卡编号与唯一证件摘要。旧卡不回填。历史采购审批记录保留，不再参与验收。 |
| 4.1.1 | 清除已停用的旧找回凭据摘要，保留原卡号、密码、会话版本与表结构。只更新未编辑的两篇原版患者指引。 |
| 4.1.2 | 解除找回密码的设备限制，清空旧设备摘要，保留手机号绑定。仅更新上版未编辑的密码指引。 |
| 4.1.3 | 更新登录与找回密码的原版知识文档，保留人工编辑内容和发布设置。原卡号、密码及号码绑定均不变。 |
| 4.1.4 | 更新两条仍为原文的患者指引，保留自编内容、发布状态及外发设置。无表结构或账号改动。 |

1. 先阻止新写入，核对没有正在结算的订单或正在接诊的就诊。记录当前服务版本、挂号量、支付净额及库存。备份原程序、配置和数据库，限制文件权限。在运行包的 deploy 目录执行 `sudo bash backup.sh --verify`。该脚本使用本机 MySQL 套接字，默认写入 `/var/backups/dongruan-his`。恢复演练只导入本次创建的归档，比较后移除本次创建的临时库。目录权限为 700，归档只供管理账号读取。
2. 停止应用，用管理账号在独立副本及目标库依次执行明确待应用的迁移。已有 3.0.8 手工库的增量文件名为 `upgrade-4.0.1.mysql.sql` 至 `upgrade-4.0.7.mysql.sql`。已完成上述版本的手工库依次追加 `upgrade-4.1.0.mysql.sql`（源码对应 `V4_1_0__patient_identity.sql`）和 `upgrade-4.1.1.mysql.sql`（源码对应 `V4_1_1__phone_reset.sql`）。再执行 `upgrade-4.1.2.mysql.sql`（源码对应 `V4_1_2__phone_devices.sql`）和 `upgrade-4.1.3.mysql.sql`（源码对应 `V4_1_3__patient_login.sql`）。再执行 `upgrade-4.1.4.mysql.sql`（源码对应 `V4_1_4__window_verification.sql`）。手工库只按版本顺序执行尚未应用的增量。任一出错即停，不跳过失败脚本。核对 73 张业务表和原业务量。
3. 安装程序，保持原环境文件和密钥。启动服务，运行 `bash check.sh http://127.0.0.1:8092`，端口按站点替换。管理员在人员目录开通独立的 NURSE 工号并单独交付口令。原有账号库不会自动插入护士，也不重置旧密码。
4. 若尚未放行业务，启动失败时先切回原程序并保留兼容增量表，检查旧服务和账目。已产生新交易时须停写并核对增量，请勿直接覆盖原库。恢复备份应先在独立库校验，再切换连接。任何环境都不把环境文件、密钥、备份或凭据放进网站目录。

## 7　排查

```sh
sudo journalctl -u dongruan-his -n 80 --no-pager
sudo systemctl restart dongruan-his
```

- 服务启动失败先核对 Java 版本、数据库账号和来源主机、库表导入、配置文件权限和口令长度。修改环境文件后要重启服务。不要把完整环境或含凭据的日志贴到公开渠道。
- 本机检查成功而域名访问失败时，核对域名、证书、Nginx 配置、上游端口和服务器网络规则。若首页登录后接口失败，检查代理是否传递 `X-Session` 且未缓存 `/api/`。
- 变更前备份专用数据库、JAR 和现有配置。相同库表结构的小版本升级只替换 JAR，保留原环境文件。可先用 `sudo install -m 644 ../dongruan-his.jar /opt/dongruan-his/next.jar` 写新文件，再在同一目录内改名切换。重启后执行检查。失败时切回已备份的兼容 JAR 与配置。涉及表结构变化时先在测试库验证迁移和回退，禁止重新导入初始化脚本覆盖数据。
- 该方案运行单个应用进程，适用于课程展示。服务器上线仍需目标环境的实际证书、域名、数据库授权与部署验收。

## 云医助手的知识库与外部模型

新库由 `prepare.sh` 初始化。已有环境先备份程序、数据库和受限配置。已经有 Flyway 记录的库沿用上文迁移命令。没有迁移历史且一直使用离线脚本的库，由数据库管理员先核对版本，再按顺序执行缺少的增量。不要在旧库重新执行初始化。

| 已完成的版本 | 下一步 | 预期结果 |
| --- | --- | --- |
| 3.0.4 | `upgrade-3.0.5.mysql.sql` | 建立 assistant_profile 与 rag_document，初始关闭外部整理，新增两篇本地文档 |
| 3.0.5 | `upgrade-3.0.6.mysql.sql` | 增加 48 篇本地办事说明，保留同名旧文档和下架状态 |
| 3.0.6 | `upgrade-3.0.7.mysql.sql` | 仅修订原样发布的候补名额说明，保留自行编辑和授权过的条目 |
| 3.0.7 | `upgrade-3.0.8.mysql.sql` | 增加 visit_intake 保存自述、版本、来源与本次授权，不覆写病历 |

新装的默认样例可在 ROOT 的「云医助手配置 → 知识文档」查看 61 篇预装文档。自定义过的站点以实际发布状态为准。检索「候补有号后能保留多久」应显示最多 10 分钟，最晚到该时段开始。升级不要求修改模型开关、密钥或工作账号。

旧服务器需要在受限环境文件中单独设置 HIS_RAG_MASTER_KEY，取 32 个随机字节的 64 位十六进制表示。新装环境由脚本生成。该值用于保护数据库中的模型密钥，不能把 DeepSeek API Key 当作保护密钥。限制配置文件的读取权限，单独保管备份。环境变更需重启应用，后台正常换密钥、上下架知识均无需重启。恢复数据库时需匹配原保护密钥。若保护密钥丢失，配置新保护密钥后由 ROOT 重新录入服务密钥。请在使用 HTTPS 的管理端操作，避免在投影和录屏时配置。

1. 用 ROOT 打开管理端「综合管理 → 云医助手配置」，在「知识文档」试问，先确认本地来源。运营工号 M001 无权进入该页。
2. 在「模型设置」选择「填写密钥」，保存后点「检测连接」。这一步请求[模型列表](https://api-docs.deepseek.com/zh-cn/api/list-models/)，成功表示账号可访问所选模型。生成是否可用需另用获准的说明试问。
3. 如需启用，勾选「允许用户选择 DeepSeek 整理与健康问答」并保存，确认外部请求范围与可能的费用。办事整理只发送获准片段。患者健康问题未命中时，经逐次同意仅发送本次问题，不附带就诊资料。模型请求使用[对话补全接口](https://api-docs.deepseek.com/zh-cn/api/create-chat-completion/)。不需在浏览器或反向代理中配置密钥。
4. 不再需要时取消勾选并保存，或选「清除密钥并停用生成」。清除后台密钥不会删去服务器环境变量。若要彻底撤销密钥，还应由持有人在服务提供方停用原密钥。
5. 回退程序前检查服务是否仍有未完成业务。仅回退到上一修订时保留新增表，恢复旧程序并核对入口和账目。若需要恢复整库，先保存升级后新增的数据，另用隔离库演练，避免覆盖新增流水。

## 诊前自述迁移

新库安装与迁移必须包含 V3_0_8。已有迁移历史的库沿用原迁移工具。手工维护的库从现有版本按顺序执行增量脚本。不要将 sample-intake.sql 作为升级脚本执行。该文件只为受控教学样例提供自述和既往记录，不适用于真实患者数据。
