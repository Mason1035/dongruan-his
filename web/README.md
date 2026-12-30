**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 患者、医护与管理三端入口 |
| 日期 | 2026 年 12 月 30 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |
| 版本 | 4.1.0 |

<div style="break-after:page;page-break-after:always"></div>

# 患者、医护与管理三端入口

患者登录输入框接受三类账号并保留密码校验。三维导览另有平面与文字模式。管理端运营分析集中显示六项指标、趋势、排名和候诊时长分段，使用原有业务口径。安卓客户端从独立患者入口构建。

三个入口共用 Vue 应用。[应用入口](src/main.ts) 注册路由，[请求封装](src/api.ts) 识别访问入口，[页面框架](src/Shell.vue) 根据当前身份组织工作区。

| 地址 | 使用者 | 重点页面 |
| --- | --- | --- |
| `/patient` | 患者及授权代办人 | [就医首页](src/views/PatientPortal.vue) · [报告中心](src/views/report-center/ReportCenter.vue) · [健康时间轴](src/views/health-records/HealthRecords.vue) |
| `/workbench` | 护士、医生、医技和药房等岗位 | [分诊](src/views/nursing/Triage.vue) · [接诊](src/views/Clinic.vue) · [处方流转](src/views/rx/RxWorkflow.vue) |
| `/admin` | 运营与系统管理员 | [管理中心](src/views/AdminConsole.vue) · [运营统计](src/views/Operations.vue) · [云医助手配置](src/views/AssistantAdmin.vue) |

按[项目说明](../README.md)先启动 Java 服务。进入 `web` 目录后，`npm test` 运行前端单元测试，`npm run build` 执行类型检查并生成静态资源。跨岗位操作见[浏览器联调指南](../e2e/)。
