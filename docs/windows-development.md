# Windows 本地开发

Java 服务在 Windows 上运行，MySQL 和 Redis 在 Docker Desktop 的 Linux 容器中运行，由 Kind 管理。当前根 `pom.xml` 使用 Java 17。

## 工具检查

安装 JDK 17、Maven 3.9.x、WSL 2、Docker Desktop、Kind 和 kubectl 后，重新打开 PowerShell，检查：

```powershell
java -version
mvn -version
wsl --status
docker info
kind version
kubectl version --client
```

Docker Desktop 必须已启动并使用 Linux 容器。Java 和 Maven 的命令成功不代表 Docker 引擎已经可用；`docker info` 也必须成功。

如果 Windows 尚未启用 WSL 和虚拟机平台，可在管理员 PowerShell 中运行仓库的功能启用脚本：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\enable-wsl.ps1
```

脚本不会自动重启。若 `.tiny-oomall-run\wsl-features.json` 中的 `RestartNeeded` 为 `true`，先保存工作并重启 Windows。该脚本只启用 Windows 功能；重启后仍需确认 WSL 运行时已安装：

```powershell
wsl --install --no-distribution
wsl --update
wsl --version
```

仅使用 Docker Desktop 时不需要额外安装 Ubuntu 发行版。安装、启用功能或更新运行时如提示需要管理员权限，应在管理员 PowerShell 中执行。最后打开 Docker Desktop，等待引擎就绪，再执行 `docker info`。

## 部署基础设施

以下命令均在仓库根目录执行：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\setup-local-infra.ps1
```

脚本创建或复用名为 `tiny-oomall` 的 Kind 集群，并从 `k8s/infrastructure.yaml` 部署 MySQL、Redis 及其数据库初始化配置。集群按需拉取镜像，访问配置保存在已被 Git 忽略的 `.tiny-oomall-run\kubeconfig`。

需要后续实验的 RocketMQ、Elasticsearch、Nacos 时执行：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\setup-local-infra.ps1 -AllServices
```

脚本等待 MySQL 和 Redis 就绪。其他组件是否成功启动，需通过 `kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall get pods` 检查。已部署的其他组件不会因下次省略 `-AllServices` 而被删除。

在两个独立终端分别执行以下命令，并保持终端运行：

```powershell
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall port-forward --address 127.0.0.1 service/mysql 3307:3306
```

```powershell
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall port-forward --address 127.0.0.1 service/redis 6380:6379
```

## 运行业务服务

各开一个终端：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\run-local.ps1 -Module customer
powershell -ExecutionPolicy Bypass -File .\scripts\run-local.ps1 -Module shop
powershell -ExecutionPolicy Bypass -File .\scripts\run-local.ps1 -Module product
```

每条命令会构建对应模块及 `core`，随后在前台运行服务。已构建且代码未修改时可添加 `-SkipBuild`。Product 通过 HTTP 调用 Shop，因此需要同时运行 Shop。三个服务共用 Redis；各自使用 `customer`、`shop`、`product` 数据库，Flyway 会自动创建业务表。

脚本统一使用 MySQL `3307` 和 Redis `6380`，覆盖各模块原有的端口差异。可通过 `-MysqlPort` 和 `-RedisPort` 指定其他本地转发端口。数据库凭据沿用仓库的本地开发配置。此处的 JDBC 连接选项仅用于本机开发。

检查健康状态：

```powershell
Invoke-RestMethod http://127.0.0.1:8081/actuator/health
Invoke-RestMethod http://127.0.0.1:8082/actuator/health
Invoke-RestMethod http://127.0.0.1:8083/actuator/health
```

应分别返回 `status: UP`。按 Ctrl+C 停止各服务及端口转发。数据库仍保存在 Kind 集群的数据卷中；删除 Kind 集群会丢失其中的开发数据。

## 测试

Docker 引擎可用后执行完整测试和构建：

```powershell
mvn -B verify
```

如果 Docker Desktop 的默认端点对 Testcontainers 返回 HTTP 400，可在当前 PowerShell 中指定 Linux 引擎和兼容的 API 版本：

```powershell
$env:DOCKER_HOST = 'npipe:////./pipe/dockerDesktopLinuxEngine'
mvn -B verify '-Dapi.version=1.44'
```

现有集成测试通过 Testcontainers 创建独立的 MySQL 容器，需能拉取 `mysql:8.4` 及 Testcontainers 的辅助镜像。它们不复用上述端口转发数据库。

仅验证不依赖容器的测试时可执行：

```powershell
mvn -B test '-Dtest=*Test,!*IntegrationTest' '-Dsurefire.failIfNoSpecifiedTests=false'
```

`run-local.ps1` 的构建使用 `-DskipTests`，不能代替完整测试验收。订单、支付、搜索和网关的完整业务能力仍需按开发手册继续实现。
