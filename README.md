# Flash Order · 限量商品下单与库存预占

**Java 后端个人作品集项目。** 限量商品开售后，订单先预占库存，确认时计入已售，取消或超时后释放。项目通过两个独立运行的 Spring Boot 服务，验证并发抢购、请求重试和跨服务超时下的库存一致性。

[快速运行](#快速运行) · [复现跨服务超时](#复现跨服务超时) · [测试与压测](#测试与压测)

**验收结果**　10 个真实 MySQL 集成测试全部通过。两轮 JMeter 各发 1,000 次请求争抢 100 件库存，每轮恰好预占 100 件。

## 最值得看的场景

**库存已经预占成功，订单服务却没收到响应。** 客户端看到 503 后，用同一个订单号重试。库存服务返回原来的预占结果，重复请求只预占一次。订单服务重启后，后台任务也能继续处理数据库里尚未完成的订单。

```mermaid
sequenceDiagram
    participant C as 客户端
    participant O as 订单服务
    participant I as 库存服务
    C->>O: PUT /orders/{orderId}
    O->>O: 保存待预占状态
    O->>I: 按订单号预占
    I->>I: 提交预占与库存事务
    O-->>C: 库存响应超时，返回 503
    C->>O: 沿用同一订单号和参数重试
    O->>I: 再次请求预占
    I-->>O: 返回已有预占结果
    O-->>C: RESERVED
```

## 技术亮点

| 问题 | 实现 |
| --- | --- |
| 多笔订单争抢同一 SKU | 用带 `WHERE sku = ? AND available >= ?` 条件的 SQL 原子预占，根据更新行数判断结果。MySQL 表约束校验库存守恒。[库存 SQL](inventory-service/src/main/java/com/flashorder/inventory/InventoryMapper.java) · [表结构](inventory-service/src/main/resources/inventory-schema.sql) |
| 超时后同一笔订单重复下单 | 先以 `order_id` 主键占住预占记录，再在同一事务里扣可用库存。重复请求读取已有结果，参数变更返回冲突。[库存事务](inventory-service/src/main/java/com/flashorder/inventory/InventoryService.java) |
| 确认、取消和到期任务同时执行 | 三条路径竞争同一条预占记录的行锁，以数据库时间判断截止点。同一条预占只进入一个终态，计数变更在同一事务提交。[库存事务](inventory-service/src/main/java/com/flashorder/inventory/InventoryService.java) · [到期任务](inventory-service/src/main/java/com/flashorder/inventory/InventoryExpiry.java) |
| 库存已提交，订单状态未更新 | 订单先持久化操作意图。收到响应后按旧状态有条件更新，待处理订单由后台任务重试，逐步收敛到库存侧结果。[订单状态推进](order-service/src/main/java/com/flashorder/order/OrderService.java) · [后台恢复](order-service/src/main/java/com/flashorder/order/OrderRecovery.java) |

## 架构

订单服务和库存服务通过 HTTP 协作，每个服务使用独立的 MySQL schema。每笔订单对应一种商品，可以购买多件。项目用确认接口模拟支付完成。

```mermaid
flowchart LR
    Client["客户端 / JMeter"] -->|"下单、确认、取消"| Order["订单服务 · 8080"]
    Order -->|"预占、查询、确认、取消"| Inventory["库存服务 · 8081"]
    Order --> OrdersDb[("flash_orders")]
    Inventory --> InventoryDb[("flash_inventory")]
```

**技术栈**为 Java 21、Spring Boot 4.0.10、MyBatis 4.0.1、MySQL 8.0（InnoDB）、JUnit 5 和 JMeter 5.6.3。

## 快速运行

以下步骤使用 Windows PowerShell。

1. 用 IntelliJ IDEA 打开根目录的 [pom.xml](pom.xml)，选择 JDK 21。准备 Maven 3.6.3+ 和 MySQL 8.0.16+。
2. 在 Navicat 或 MySQL 客户端中，以管理员身份执行 [db/setup-local.sql](db/setup-local.sql)。执行前在 SQL 编辑器里替换两个密码占位符。
3. 在项目根目录打开 PowerShell。服务启动时会创建表。以下命令在同一窗口设置连接信息并构建项目，两个密码会分别提示输入。

```powershell
$dbPort = 3306
$env:INVENTORY_DB_URL = "jdbc:mysql://127.0.0.1:$dbPort/flash_inventory?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
$env:ORDER_DB_URL = "jdbc:mysql://127.0.0.1:$dbPort/flash_orders?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
$env:INVENTORY_DB_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host '库存库密码' -AsSecureString)).Password
$env:ORDER_DB_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host '订单库密码' -AsSecureString)).Password
mvn clean verify
```

设置两个 DB URL 后，Maven 会运行 10 个真实 MySQL 集成测试。缺少对应的 URL 时，相关测试会显示为跳过。数据库账号默认是 `flash_inventory` 和 `flash_orders`，可通过 `INVENTORY_DB_USER` 和 `ORDER_DB_USER` 覆盖。MySQL 用其他端口时修改上面的 `$dbPort`。

4. 在同一 PowerShell 中启动两个 JAR。默认端口为 8081、8080，均绑定到本机。

```powershell
$inventoryProcess = Start-Process java -WindowStyle Hidden -PassThru -ArgumentList '-jar','inventory-service/target/inventory-service-1.0.0-exec.jar'
$orderProcess = Start-Process java -WindowStyle Hidden -PassThru -ArgumentList '-jar','order-service/target/order-service-1.0.0.jar'
```

如果端口已占用，启动前设置 `INVENTORY_PORT`、`ORDER_PORT`，并把 `INVENTORY_URL` 指向新的库存服务地址。需要看启动日志时，可以在分别配置了数据库变量的两个终端用 `java -jar 路径` 前台运行。结束演示时可运行 `Stop-Process -Id $orderProcess.Id,$inventoryProcess.Id`。

5. 看见库存服务启动后执行 [db/seed-demo.sql](db/seed-demo.sql)。然后发出一笔订单、重试一次，再确认。

```powershell
$id = 'demo-' + [guid]::NewGuid().ToString('N')
$url = "http://127.0.0.1:8080/orders/$id"
$body = @{ sku = 'demo-sku'; quantity = 1 } | ConvertTo-Json -Compress
Invoke-RestMethod -Method Put -Uri $url -ContentType 'application/json' -Body $body
Invoke-RestMethod -Method Put -Uri $url -ContentType 'application/json' -Body $body
Invoke-RestMethod -Method Post -Uri "$url/confirm"
Invoke-RestMethod -Uri 'http://127.0.0.1:8081/inventory/stock/demo-sku'
```

两次下单应返回同一个 `RESERVED`。确认后订单变成 `CONFIRMED`，库存中这件商品从 `reserved` 转入 `sold`。把 `/confirm` 换成 `/cancel` 可演示取消。要快速观察自动释放，可在启动库存服务前将 `INVENTORY_HOLD_SECONDS` 设为 `5`，下单后等待约 5–7 秒再查询订单。

## HTTP 接口

| 服务 | 接口 | 行为 |
|---|---|---|
| 订单 | `PUT /orders/{orderId}` | 请求体 `{"sku":"demo-sku","quantity":1}`，数量为正整数。相同订单号和参数用于重试 |
| 订单 | `GET /orders/{orderId}` | 返回当前订单状态和预占截止时间 |
| 订单 | `POST /orders/{orderId}/confirm` | 确认预占并正式计入已售 |
| 订单 | `POST /orders/{orderId}/cancel` | 取消预占并回补库存 |
| 库存 | `GET /inventory/stock/{sku}` | 返回总量、可用、预占和已售四个数字 |
| 库存 | `GET /inventory/reservations/{orderId}` | 查看预占状态，顺带结算已过期的预占 |

库存的写接口供订单服务使用。售罄返回 HTTP 200 和 `SOLD_OUT`，SKU 不存在返回 HTTP 200 和 `SKU_NOT_FOUND`。同一订单号改用其他 SKU 或数量会返回 409。订单与库存通信失败时，订单保留待处理状态并返回 503。重新发起原操作时沿用同一订单号。支付相关动作在本项目中由确认接口模拟。

## 复现跨服务超时

启动前，将库存服务的 `DEMO_DELAY_ORDER_ID` 设为一个从未使用的订单号，例如 `timeout-demo-001`，再将 `DEMO_DELAY_MS` 设为 `3200`。库存接口会在第一次为该订单成功预占并**提交事务后**延迟返回。订单服务调用库存的默认超时为 1000 ms，可通过 `INVENTORY_TIMEOUT_MS` 修改。

1. 用该订单号下单，订单接口应返回 **503**。
2. 查订单可看到 `PENDING_RESERVATION`，查库存可看到预占数量已增加一次。
3. 立即用同一个订单号、SKU 和数量重试，应看到 `RESERVED`，可用库存和预占数量均保持第 2 步的值。

这条路径也在 [OrderFlowTest.java](order-service/src/test/java/com/flashorder/order/OrderFlowTest.java) 里自动验证。演示结束后可移除上述两个 `DEMO_DELAY_*` 环境变量。

## 测试与压测

JUnit 用真实 HTTP 和 MySQL 验证。库存测试包括最后 1 件被两笔订单抢购、240 个请求抢 100 件库存以及同一订单的并发重试。订单测试包括 HTTP 超时重试、服务重启恢复、确认与取消竞争、确认与到期竞争、到期回补。

[GitHub Actions](.github/workflows/mysql-integration.yml) 启动 MySQL 8.0，初始化两个 schema，运行 `mvn verify`，并检查两个模块都执行了测试且跳过数为零。

### 重跑 JMeter

在设置过库存数据库环境变量的 PowerShell 中运行。每次调用都创建一个新 SKU，并初始化 100 件库存。压测读写本地演示数据库，库存服务按默认预占时间运行即可。

```powershell
$jmeter = 'C:/tools/apache-jmeter-5.6.3/bin/jmeter.bat'
./benchmark/run.ps1 -JMeterBat $jmeter -DatabasePort $dbPort
./benchmark/run.ps1 -JMeterBat $jmeter -DatabasePort $dbPort
```

将 `$jmeter` 换成本机路径。如果 `mysql` 未加入 PATH，使用 `-MySql` 指定客户端路径。通过 `-Sku` 也可以指定已初始化的 SKU。

脚本默认发 1,000 个请求（40 线程 × 25 次，1 秒启动全部线程），把样本、JSON 汇总和 HTML 报告写到 `benchmark/local/`。验收要求预占 100 笔、售罄 900 笔、零采样错误。压测结束时须满足总量 100、可用 0、预占 100、已售 0。售罄是正常业务响应，超时按 JMeter 客户端观察到的连接或读取超时统计。

### 本机测量结果

2026-12-12 在同一台 Windows 机器上运行 JMeter 5.6.3、两个独立的服务 JAR 和 MySQL 8.0.42，使用 JDK 21。两轮共用同一组服务实例，每轮使用独立 SKU 和 100 件初始库存。吞吐量按首条请求开始到最后一条请求结束的时间计算。

| 轮次 | 请求数 | 预占 | 售罄 | 错误 / 超时 | 请求/秒 | P95 | 数据 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 1 | 1,000 | 100 | 900 | 0 / 0 | 204.75 | 211 ms | [汇总](benchmark/measured/2026-12-12/round-1/summary.json) · [样本](benchmark/measured/2026-12-12/round-1/samples.csv) |
| 2 | 1,000 | 100 | 900 | 0 / 0 | 237.87 | 180 ms | [汇总](benchmark/measured/2026-12-12/round-2/summary.json) · [样本](benchmark/measured/2026-12-12/round-2/samples.csv) |

每轮结束时库存总量 100、可用 0、预占 100、已售 0。表中吞吐量和延迟是本机固定负载下的实测值。
