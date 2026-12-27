# Dimlu 本地开发环境搭建（Windows）

- 日期：2026-11-29
- 适用：Windows 10/11，winget 可用
- 目标：JDK 21 + Maven + Nginx + Docker Desktop，配套 Spring Cloud 后端开发

## 前置

用**管理员权限**打开 PowerShell：开始菜单搜 `PowerShell` → 右键「以管理员身份运行」。  
所有 `winget install` 都要在这个窗口执行；普通窗口会失败。

```powershell
winget --version   # 确认 winget 可用
```

---

## 1. JDK 21（Temurin）

```powershell
winget install --id EclipseAdoptium.Temurin.21.JDK --exact --accept-source-agreements --accept-package-agreements
```

验证：

```powershell
java -version
javac -version
```

应显示 `openjdk version "21.x.x"`。

配置 `JAVA_HOME`（winget 版 MSI 通常会自己设，没设就手动）：

1. Win+R 输入 `sysdm.cpl` → 高级 → 环境变量
2. 系统变量新建 `JAVA_HOME` = `C:\Program Files\Eclipse Adoptium\jdk-21.x.x-hotspot`（以实际路径为准）
3. 系统变量 `Path` 追加 `%JAVA_HOME%\bin`
4. 确定后**重开终端**再验证：`echo $env:JAVA_HOME`

---

## 2. Maven

winget 源没有官方 Maven 包，手动安装：

1. 打开 `https://dlcdn.apache.org/maven/maven-3/`，进最新 `3.9.x` → `binaries`
2. 下载 `apache-maven-3.9.x-bin.zip`
3. 解压到 `C:\Tools\apache-maven-3.9.x`（路径不要带空格和中文）
4. 配置环境变量：
   - 系统变量新建 `MAVEN_HOME` = `C:\Tools\apache-maven-3.9.x`
   - `Path` 追加 `%MAVEN_HOME%\bin`
5. **重开终端**验证：

```powershell
mvn -version
```

应显示 Maven 版本、`Java version: 21.x` 和 `JAVA_HOME`。

> 备选：项目级用 Maven Wrapper（`mvnw`），不依赖全局 Maven，更适合开源项目。搭后端骨架时可以一并生成。

---

## 3. Nginx

```powershell
winget install --id nginxinc.nginx --exact --accept-source-agreements --accept-package-agreements
```

验证：

```powershell
nginx -v
```

常用命令（在安装目录，如 `C:\Program Files\nginx-1.31.x`）：

```powershell
start nginx        # 启动
nginx -s reload    # 重载配置
nginx -s stop      # 停止
```

|                                    |                      |
| ---------------------------------- | -------------------- |
| 注意：默认监听 80 端口，若被占用先 \`netstat -ano | findstr :80\` 查占用进程。 |

---

## 4. Docker Desktop

先装 WSL2（Docker 后端依赖）：

```powershell
wsl --install
```

然后装 Docker Desktop：

```powershell
winget install --id Docker.DockerDesktop --exact --accept-source-agreements --accept-package-agreements
```

**重启电脑**。首次启动 Docker Desktop 会提示启用 WSL2 后端，确认即可。

验证：

```powershell
docker --version
docker run hello-world
```

`hello-world` 能跑起来说明引擎正常。

---

## 5. 最终验收

新开一个管理员 PowerShell，逐条执行，全部有版本号输出即成功：

```powershell
java -version
javac -version
mvn -version
nginx -v
docker --version
docker compose version
```

`docker compose version` 要能输出——ADR-0002 定的私有化交付用 Docker Compose，这条不能少。

---

## 常见问题

| 现象                                                 | 原因                              | 处理                                                        |
| -------------------------------------------------- | ------------------------------- | --------------------------------------------------------- |
| `winget install` 报 `No applicable installer found` | 用了 `--scope user`，该包只支持 machine | 去掉 `--scope`，用管理员窗口                                       |
| `java` / `mvn` 不是内部命令                              | 环境变量没生效                         | 重开终端；检查 `Path` 是否含 `%JAVA_HOME%\bin` / `%MAVEN_HOME%\bin` |
| Docker 启动报 WSL 相关错误                                | WSL2 未装或未设为默认                   | `wsl --set-default-version 2`，再重启 Docker                  |
| Nginx 启动端口被占                                       | 80 端口已被占用                       | `netstat -ano \| findstr :80` 找 PID，改配置端口或停占用进程           |
| Maven 下载依赖慢                                        | 默认中央仓库在国外                       | 配置阿里云镜像（`~/.m2/settings.xml`），需要时我可以生成                    |

---

## 装完后的下一步

环境就绪后，P1「最小发布闭环」可以开工：Spring Cloud 骨架 + MyBatis-Plus + Draft/Revision/Release/Pointer 状态机 + RustFS 能力探测。需要我生成后端项目骨架时告诉我。
