# Windows 部署、运行、测试与数据库命令

以下命令都在项目根目录下的 PowerShell 中执行。

## 1. 部署 MySQL 和 Redis

打开 Docker Desktop，等第一条命令返回 `linux`，再执行部署脚本：

```powershell
docker info --format '{{.OSType}}'
powershell -ExecutionPolicy Bypass -File .\scripts\setup-local-infra.ps1
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall get pods
```

等待 MySQL 和 Redis 的 Pod 都显示 `1/1 Running`。如果端口转发尚未运行，打开两个 PowerShell 窗口，各执行一行，并保持窗口打开：

```powershell
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall port-forward --address 127.0.0.1 service/mysql 3307:3306
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall port-forward --address 127.0.0.1 service/redis 6380:6379
```

## 2. 运行业务服务

先在一个窗口打包三个模块，避免多个终端同时构建共享的 Core：

```powershell
mvn -B -pl customer,shop,product -am package '-DskipTests'
```

再打开三个 PowerShell 窗口，各执行一行。如果服务已经运行，直接检查健康接口即可。

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\run-local.ps1 -Module customer -SkipBuild
powershell -ExecutionPolicy Bypass -File .\scripts\run-local.ps1 -Module shop -SkipBuild
powershell -ExecutionPolicy Bypass -File .\scripts\run-local.ps1 -Module product -SkipBuild
```

另开窗口检查三个服务，预期都返回 `UP`：

```powershell
foreach ($port in 8081, 8082, 8083) {
    $health = Invoke-RestMethod "http://127.0.0.1:$port/actuator/health"
    "$port $($health.status)"
}
```

在启动服务或端口转发的窗口中按 Ctrl+C 可停止对应进程。

## 3. 运行测试

运行单元测试，不启动测试容器：

```powershell
mvn -B test '-Dtest=*Test,!*IntegrationTest' '-Dsurefire.failIfNoSpecifiedTests=false'
```

运行全部测试和打包，包括 MySQL 集成测试。保持 Docker Desktop 运行，本机使用已验证的 Linux 引擎端点和 API 版本：

```powershell
$env:DOCKER_HOST = 'npipe:////./pipe/dockerDesktopLinuxEngine'
mvn -B verify '-Dapi.version=1.44'
Remove-Item Env:DOCKER_HOST
```

集成测试会启动自己的 MySQL 容器，测试数据与本地开发数据库分开。

## 4. 访问 MySQL

直接使用 MySQL 容器里的客户端，无需在 Windows 安装 MySQL 客户端：

```powershell
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall exec -it statefulset/mysql -- mysql -u tiny_oomall -p
```

输入本地开发密码 `tiny_oomall`。进入后可查看数据库、各库的表及迁移版本：

```sql
SHOW DATABASES;
SHOW TABLES FROM customer;
SHOW TABLES FROM shop;
SHOW TABLES FROM product;
SELECT version, description, success FROM product.flyway_schema_history;
EXIT;
```

如果 Windows 已有 MySQL 客户端，或使用数据库 GUI，通过端口转发连接 `127.0.0.1:3307`，用户名和密码均为 `tiny_oomall`。命令行示例如下，最后一个参数可换成 `shop` 或 `product`：

```powershell
mysql --protocol=TCP -h 127.0.0.1 -P 3307 -u tiny_oomall -p customer
```

## 5. 访问 Redis

通过容器内的客户端验证连接和查看键数量：

```powershell
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall exec deployment/redis -- redis-cli PING
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall exec deployment/redis -- redis-cli DBSIZE
kubectl --kubeconfig .\.tiny-oomall-run\kubeconfig -n tiny-oomall exec -it deployment/redis -- redis-cli
```

`PING` 预期返回 `PONG`。在交互终端输入 `QUIT` 退出。如果已安装 Windows Redis 客户端，可通过本地转发端口执行 `redis-cli -h 127.0.0.1 -p 6380 PING`。
