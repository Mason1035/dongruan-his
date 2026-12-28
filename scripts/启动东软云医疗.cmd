@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
set "JAVA_BIN=java.exe"
if defined JAVA_HOME set "JAVA_BIN=%JAVA_HOME%\bin\java.exe"
if defined JAVA17_HOME set "JAVA_BIN=%JAVA17_HOME%\bin\java.exe"
"%JAVA_BIN%" -XshowSettings:properties -version 2>&1 | findstr /C:"java.specification.version = 17" >nul
if errorlevel 1 (
 echo 请安装 JDK 17 并设置 JAVA17_HOME。
 pause
 exit /b 1
)
set "APP=dongruan-his.jar"
if not exist "%APP%" set "APP=..\his-outpatient\target\dongruan-his.jar"
if not exist "%APP%" (
 echo 请将启动脚本与 dongruan-his.jar 放在一起。
 pause
 exit /b 1
)
echo 请保留本窗口。启动完成后，访问 http://127.0.0.1:8096/
echo 本机模拟数据在重新启动后重置。按 Ctrl+C 结束。
"%JAVA_BIN%" -Xmx512m -Duser.timezone=Asia/Shanghai -Dfile.encoding=UTF-8 -jar "%APP%" --spring.profiles.active=local --server.address=127.0.0.1 --server.port=8096 --his.sample=true
if errorlevel 1 pause
