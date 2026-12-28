**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 源码构建与本机启动 |
| 日期 | 2026 年 12 月 28 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |

<div style="break-after:page;page-break-after:always"></div>

# 源码构建与本机启动

已有 [4.0.0 运行包](https://github.com/Mason1035/dongruan-his/releases/tag/v4.0.0)时，完整解压后直接使用包内启动脚本。使用仓库源码时，先在仓库根目录执行 `bash scripts/build.sh`。

| 文件 | 用途 |
| --- | --- |
| [build.sh](build.sh) | 使用 JDK 17、Node.js 和 Maven，先构建网页，再验证 Java 模块并生成 `his-outpatient/target/dongruan-his.jar` |
| [启动东软云医疗.command](启动东软云医疗.command) | macOS 本机演示。默认使用 8096 端口，可通过 `PORT` 指定其他空闲端口 |
| [启动东软云医疗.cmd](启动东软云医疗.cmd) | Windows 本机演示。需要指定 JDK 17 时可设置 `JAVA17_HOME` |

启动后打开[本机服务大厅](http://127.0.0.1:8096/)，按[演示指南](../演示指南.md)分岗登录。若修改过端口，访问时使用对应端口。本机样例使用 H2 内存库，停止进程后本次录入的数据会清除。
