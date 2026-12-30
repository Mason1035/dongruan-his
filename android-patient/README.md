**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 安卓患者客户端使用与构建说明 |
| 日期 | 2026 年 12 月 31 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |
| 版本 | 4.1.0 |

<div style="break-after:page;page-break-after:always"></div>

# 东软云医院 · 患者端 1.0.2

本应用仅供课程实训。请使用虚构姓名、模拟证件、模拟手机号和测试密码。缴费为模拟操作，核验码由教学窗口当面交付，报告和导诊仅用于演示。

[下载签名 APK](https://github.com/Mason1035/dongruan-his/releases/download/android-v1.0.2/dongruan-patient-1.0.2.apk) · [下载独立源码包](https://github.com/Mason1035/dongruan-his/releases/download/android-v1.0.2/dongruan-patient-1.0.2-source.zip) · [查看患者端页面源码](../web/patient-app/)

## 安装和使用

1. 在 Android 手机上下载 `dongruan-patient-1.0.2.apk`，用系统文件管理器打开并安装。最低系统版本为 Android 8.0，使用前请更新 Android 系统 WebView。应用只申请联网权限。
2. 打开“东软云医院”，可先查七天号源。已有患者可输入就诊卡号、登记的身份证号或已绑定的手机号，再输入就诊卡密码。核验码不能用于登录。
3. 首页可挂号、改约、报到、模拟缴费或查看电子就诊卡。“就诊档案”中可查报告、处方、费用和健康时间轴。“院内导览”可查楼层和目的地。“消息”中可处理提醒和随访。“我的”中可切换经授权的家人、管理账号和退出登录。
4. 下载单据时在系统文件选择器确认存放位置。日历提醒导出为 `.ics`，请用支持该格式的日历应用导入。改约或退号后要手动更新提醒。退出登录不会删除已导出的文件。
5. 如果启动时无法连接，先重试，仍失败时可在提示页面切换线路。两条线路共用医院服务，切换后请重新登录。共用设备用完请主动退出账号。

## 建卡、绑号与找回密码

1.0.2 可直接覆盖安装同一签名的旧版。新版修复了部分设备的就诊卡重影、夜间挂号凭证的文字对比度和诊室号搜索，费用明细可逐笔核对合并付款单、渠道流水与原收款人。

[1.0.1](https://github.com/Mason1035/dongruan-his/releases/tag/android-v1.0.1) 可供归档查阅。[1.0.0 归档](https://github.com/Mason1035/dongruan-his/releases/tag/android-v1.0.0) 保留原有页面，无法在更新后的教学站完成这些操作。

| 办理事项 | 先在窗口核对 | 患者在手机上操作 |
| --- | --- | --- |
| 自助建卡 | 挂号窗口核对姓名、模拟证件及选填的手机号 | 选择「自助建卡」，提交相同资料、建卡核验码和自设密码 |
| 绑定或换绑 | 管理员核对原卡、姓名和拟绑定的号码 | 登录本人卡，进入「我的 → 账号安全」，填写新号码、绑号核验码和原密码 |
| 找回密码 | 管理员核对原卡、姓名和已绑定的号码 | 在任意设备点「忘记密码」，输入原号码、重置核验码和新密码，再重新登录 |

核验码仅限本次办理，为 8 位数字，5 分钟内使用一次。系统不发短信，患者页不提供领码按钮。遗失、过期或未绑定手机号时请到窗口核对。重置后原登录及家庭授权失效。

## 客户端边界

- 包名为 `cn.dongruan.his.patient`。独立 Vue 入口随 APK 安装，Android Activity 使用系统 WebView 加载包内资源。账号和门诊数据复用医院服务，联网才能查询或办理业务。
- 主线路为 `https://139.196.97.26`，备用线路为 `https://dongruanyun.xyz`。应用按系统信任链校验证书，不处理明文 HTTP。备用域名的可用性取决于当前网络和服务器配置。
- 页面只有患者入口。构建检查会拒绝引入工作台、管理、医生开单等独立模块。客户端限制请求的来源、路径和方法，使用患者入口请求头，并检查登录、切卡、刷新响应中的身份。实际权限仍由医院服务器按角色和患者授权核验。
- 应用不内置账号、密码或模型密钥。系统返回键优先关闭弹窗和表单。冷启动重新登录，夜间模式和大字偏好保存在本机。系统文件选择器仅接收应用生成的 PDF、ICS 和模拟影像 SVG。拨打咨询电话只打开拨号界面。
- 这是 Android 宿主与本地前端组成的混合应用。更新包内页面需要重新构建 APK。后端接口变动时，请同时核对 `EndpointPolicy.java` 和患者流程测试。

## 从源码构建

解压后保留 `android-patient` 与 `web` 同级的结构。从两者所在的根目录运行命令。前端依赖锁定在 `web/package-lock.json`，无需在手机上运行 Java 后端。

构建环境为 macOS 或 Linux、Bash、zip、JDK 17、Node.js 24、npm、Android SDK Platform 36 和 Build Tools 36.0.0。请将 `ANDROID_HOME` 设为 SDK 的绝对路径，并确保命令行可以运行 `java`、`javac`、`jar`、`npm` 和 `node`。

```bash
(cd web && npm ci)
export ANDROID_HOME="$HOME/Library/Android/sdk"
export DR_KEYSTORE="$HOME/.dongruan-patient/patient.p12"
export DR_STORE_PASS_FILE="$HOME/.dongruan-patient/key.pass"
export DR_KEY_ALIAS=patient
bash android-patient/build.sh
```

上面的目录仅为示例，请替换成实际位置。构建脚本使用 PKCS#12 签名文件，库口令与密钥口令相同，口令文件只放一行。若要覆盖升级已分发的版本，需保留原签名密钥、包名，并递增 `AndroidManifest.xml` 中的 `versionCode`。私钥与口令均不随源码分发。

首次独立试编译且没有现成密钥时，可以先在项目目录外执行以下命令，再运行上方构建步骤。新密钥签出的应用无法覆盖原签名版本。

```bash
(
  set -euC
  umask 077
  mkdir -p "$HOME/.dongruan-patient"
  cd "$HOME/.dongruan-patient"
  test ! -e patient.p12 && test ! -e key.pass || exit 1
  openssl rand -base64 32 > key.pass
  keytool -genkeypair -alias patient -keystore patient.p12 -storetype PKCS12 \
    -keyalg RSA -keysize 3072 -validity 10000 -storepass:file key.pass \
    -dname "CN=Dongruan Patient Course" -noprompt
)
```

构建输出为 `android-patient/build/patient-1.0.2.apk`。脚本会运行前端类型检查、患者角色及文件传递测试、Java 请求策略和文件格式测试，再打包、对齐、签名并校验权限。调试时请使用独立的本地数据，避免在公网写入测试记录。不要把签名文件、口令、缓存或模拟器目录加入源码包。

项目和第三方声明见根目录 `LICENSE`、`NOTICE` 及包内 `assets/third-party-licenses.txt`、`assets/inter-ofl.txt`、`assets/qrcode-license.txt`。登录页沿用项目的成都中医药大学附属医院院景，仅作课程展示。
