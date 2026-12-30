**软件工程课程设计 · 第三组**

| 项目名称 | 东软云医院管理系统 |
| --- | --- |
| 文档名称 | 域名与公网 IP 的 HTTPS 部署和续期 |
| 日期 | 2026 年 12 月 30 日 |
| 组长 | 何宇轩 |
| 组员 | 吴江、何睿、贾钧翔、张艺楷、邸鑫业 |
| 版本 | 4.1.0 |

<div style="break-after:page;page-break-after:always"></div>

# 域名与公网 IP 的 HTTPS 部署和续期

这份说明适用于一台已经通过公网 IP 提供 HTTPS 的 Linux 服务器。新增域名沿用同一个门诊应用和数据库，两套证书分别签发、分别续期。切换前请先完成[单机部署与升级手册](README.md)的本机检查。何睿负责服务器部署与证书维护，何宇轩复核服务配置，邸鑫业验证两个入口。

文中的 `demo.example.org` 和 `192.0.2.10` 都是示例。请在部署副本中换成自己的域名和公网 IPv4。域名、证书和运维账号由实际部署者管理。不要提交机密配置、私钥、数据库备份或线上登录凭据。

## 1　先确认两个入口各自的目标

| 访问方式 | 正确结果 | 异常时检查 |
| --- | --- | --- |
| `http://192.0.2.10/patient` | 308 跳转到 `https://192.0.2.10/patient` | 原 IP 虚拟主机、默认站点 |
| `http://demo.example.org/patient` | 启用后 308 跳转到 `https://demo.example.org/patient` | 域名虚拟主机和跳转目标 |
| 任一主机的 `/.well-known/acme-challenge/` 下的有效验证文件 | 80 端口直接返回相应文件内容 | 安全组、云平台访问限制、Nginx 路径和文件权限 |
| 两个 HTTPS 入口 | 分别出示覆盖本地址的受信证书，均显示同一应用版本 | IP 证书的 IP 地址字段、域名证书的 DNS 名称、Nginx 的证书选择 |

在 DNS 服务商处先检查已有记录。根域使用主机记录 `@`，记录类型为 A，指向目标 IPv4。确认没有冲突的 A 或 CNAME。只有 IPv6 路径也能提供验证文件及站点时才发布 AAAA。验证解析可以先查询服务商分配的权威服务器，再从外部网络检查公共解析。

```sh
dig @223.5.5.5 demo.example.org A +noall +comments +answer
dig @119.29.29.29 demo.example.org A +noall +comments +answer
dig demo.example.org AAAA +short
```

若权威服务器已有 A 记录而公共查询仍为 `NXDOMAIN`，请查看注册局是否暂停了解析，并核对上级域的委派。阿里云信息模板和域名本身分别有实名状态。模板通过后应再确认域名已完成关联。使用中国内地服务器时，公开网站前需完成相应备案和接入要求，按核准信息展示备案号。未满足要求时不要开放域名业务页面。

## 2　只开放域名验证路径

先备份原 IP 站点、续期服务与 Nginx 配置。在现有 IP 虚拟主机上保留原有 80 和 443 监听、证书与续期方式。以裸 IP 建立 TLS 的客户端可能不发送服务器名称。请确认这个地址对应的默认 HTTPS 站点仍使用 IP 证书，避免多个站点同时声明同一地址的 `default_server`。

在 Nginx 的 `http` 上下文新增下列临时域名配置。将它放入独立文件，文件名应与正式域名配置一致，便于原位替换。不要覆盖 IP 配置。首次申请前还没有域名证书，临时配置无需引用任何证书。

```nginx
server {
    listen 80;
    server_name demo.example.org;
    if ($host != demo.example.org) { return 404; }
    location ^~ /.well-known/acme-challenge/ {
        root /var/www/drhis-acme;
        default_type text/plain;
        try_files $uri =404;
    }
    location / { return 503; }
}
```

以下示例使用 Certbot 的 webroot 验证。先在服务器上建立目录，检查配置并平滑重载。临时探针使用唯一文件名，仅在验证时保留。

```sh
sudo install -d -m 0755 /var/www/drhis-acme/.well-known/acme-challenge
sudo nginx -t && sudo systemctl reload nginx
probe=$(sudo mktemp /var/www/drhis-acme/.well-known/acme-challenge/check-XXXXXXXX)
token=$(basename "$probe")
printf '%s' "$token" | sudo tee "$probe" >/dev/null
sudo chmod 0644 "$probe"
printf 'http://demo.example.org/.well-known/acme-challenge/%s\n' "$token"
```

从外部网络访问输出的地址，确认其内容与文件名一致。随后在创建文件的同一终端执行 `sudo rm -- "$probe"` 清理本次探针。若返回云平台拦截页、跳转到其他主机或根本没有解析，先处理原因，再请求签发。

## 3　签发并启用域名

使用已安装的 Certbot 和服务器现有的 ACME 账户。下列命令只申请域名证书。首次使用证书服务时，由维护人员先按服务商要求创建账户并确认条款。若使用独立虚拟环境，请将 `certbot` 换成实际可执行文件的绝对路径。

```sh
sudo certbot certonly --webroot -w /var/www/drhis-acme \
  --cert-name demo.example.org -d demo.example.org --key-type ecdsa
sudo certbot certificates --cert-name demo.example.org
```

证书签发成功且上线条件满足后，把临时域名配置替换为[正式域名模板](dongruan-his.nginx.conf)。替换模板中所有 `demo.example.org`，核对证书路径、限流区名称和本机后端端口。保留验证路径，确保配置目录中只有一个该域名的 80 端口站点。执行 `sudo nginx -t`，成功后执行 `sudo systemctl reload nginx`。有报错或站点冲突警告时恢复本次变更前的配置，检查通过后再重载。

### 保护登录和建卡入口

域名和原 IP 的 80 端口保留 ACME 文件验证，其余请求以 308 跳转到各自的 HTTPS 入口。对每个已验证证书和自动续期的 443 站点，在 `server` 中设置下列两行。模板已包含，勿重复添加。

```nginx
proxy_hide_header Strict-Transport-Security;
add_header Strict-Transport-Security "max-age=31536000" always;
```

应用与 Nginx 在同一主机，端口仅绑定回环地址。代理用 `proxy_set_header X-Forwarded-Proto $scheme` 覆盖客户端传入的协议头。若某个 `location` 另有 `add_header`，需核对该位置仍输出一条 HSTS。用 `bash check.sh https://demo.example.org` 检查患者页及正常、未登录和错误响应。

[HSTS 对裸 IP 不生效](https://www.rfc-editor.org/rfc/rfc6797#section-8.1.1)。分享链接时请写明 HTTPS。域名策略只覆盖当前主机，有效期一年，未启用子域继承或预加载。浏览器记住策略后，停用时须在有效 HTTPS 上先返回 `max-age=0`，并保留可正常访问的 HTTPS 服务。

## 4　续期和验证

先查现有定时器与 Certbot 续期配置。已有服务若通过 `--cert-name` 只管理 IP 证书，就需单独调度域名续期。已有全量续期任务时，检查它是否已覆盖新证书，避免重复调度。

```sh
systemctl list-timers --all
sudo certbot renew --cert-name demo.example.org --dry-run
```

域名证书已签发后，可在独立的 systemd 服务中调用 `certbot renew --cert-name demo.example.org --non-interactive`，每日检查两次，和已有 IP 任务错开。将以下脚本以可执行的普通文件安装到 `/etc/letsencrypt/renewal-hooks/deploy/`，归服务器管理员所有，其他用户不可写。替换示例证书名称，按本机安装位置核对命令。保留 IP 证书自己的部署钩子。

```sh
#!/bin/sh
set -eu
[ "${RENEWED_LINEAGE:-}" = /etc/letsencrypt/live/demo.example.org ] || exit 0
/usr/sbin/nginx -t -q
/usr/bin/systemctl reload nginx
```

模拟续期验证证书申请通道，默认不会执行部署钩子。实际续期后还应比对外网证书有效期和服务日志。检查域名时使用正常公共解析，验证证书链和主机名。不要关闭 TLS 校验。

```sh
curl -sS -o /dev/null -w '%{http_code} %{redirect_url}\n' http://192.0.2.10/patient
curl -sS -o /dev/null -w '%{http_code} %{redirect_url}\n' http://demo.example.org/patient
bash check.sh https://192.0.2.10
bash check.sh https://demo.example.org
```

最后分别打开服务大厅、患者服务、医护工作台和管理中心。IP 和域名属于两个浏览器来源，请分开登录，勿通过 URL 传递凭据。若域名有误，优先恢复刚才备份的 Nginx 配置，保留原 IP 证书、数据库和续期任务。

## 参考资料

- [阿里云域名实名认证](https://help.aliyun.com/zh/dws/user-guide/how-to-complete-domain-name-authentication) · [暂停解析与解除](https://help.aliyun.com/zh/dws/support/how-to-unlock-a-domain-name-that-is-in-the-serverhold-or-clienthold-state)
- [阿里云中国内地服务器备案要求](https://help.aliyun.com/zh/icp-filing/not-for-the-record-dns-can-access-to-different-areas)
- [Let’s Encrypt 域名验证方式](https://letsencrypt.org/docs/challenge-types/) · [Certbot 续期与部署钩子](https://eff-certbot.readthedocs.io/en/stable/using.html#renewing-certificates)
