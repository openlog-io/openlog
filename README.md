# openlog

[![CI](https://github.com/openlog-io/openlog/actions/workflows/ci.yml/badge.svg)](https://github.com/openlog-io/openlog/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.openlog-io/openlog.svg?label=Maven%20Central)](https://central.sonatype.com/artifact/io.github.openlog-io/openlog/0.0.1)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

[GitHub Repository](https://github.com/openlog-io/openlog) · [Issues](https://github.com/openlog-io/openlog/issues) · [Releases](https://github.com/openlog-io/openlog/releases)

`openlog` 是一个面向 Spring Boot 3 的注解式操作日志组件。它通过 `@LogAudit` 拦截 Spring 容器管理的方法，将结构化操作记录写入数据库或本地文件。

> **许可证**：本项目基于 [Apache License 2.0](LICENSE) 发布，允许在遵守许可证条款的前提下使用、修改和分发。

## 功能

- 使用 `@LogAudit` 记录方法级操作日志；
- 支持业务类型、操作类型、业务主键、入参和出参提取；
- 支持 SpEL 表达式；
- 支持入参和出参字段脱敏；
- 支持数据库、文件或数据库加文件三种写入模式；
- 数据库写入失败时支持 fallback 文件；
- 支持 Spring Boot 自动配置；
- 不绑定具体身份认证框架，宿主应用通过扩展点提供用户、客户端地址和链路信息。

## 重要限制

`openlog` 是一个**尽力而为的操作日志组件**，不是不可丢失的合规审计存储系统。异步队列满、进程异常退出、数据库不可用或文件系统不可写时，记录可能无法保存。需要不可丢失语义时，应接入可靠消息队列或专用审计平台，并自行设计重试、告警、归档和保留策略。

组件可能记录方法入参、返回值、业务主键、异常摘要和客户端地址。启用入参或出参记录前，必须评估数据分类、访问权限、保留期限和脱敏要求。禁止记录密码、访问令牌、私钥、Cookie、完整支付凭据以及不必要的个人敏感信息。

默认 Servlet 客户端地址解析会检查常见转发请求头。只有在请求经过可信反向代理、并且代理会清理和重写这些请求头时，才可以将其用于审计参考；客户端可直接提交的请求头不能作为身份认证或不可抵赖凭据。

## 环境要求

- JDK 17 或更高版本；
- Maven 3.9 或更高版本；
- Spring Boot 3.x；
- 可写的 JDBC `DataSource`（仅在数据库写入模式下需要）；
- 编译宿主应用时建议开启 `-parameters`，以便按方法参数名解析 SpEL。

## 构建和测试

```bash
mvn clean test
mvn clean package
```

项目不依赖私有仓库。所有构建依赖均应从公开 Maven 仓库解析。

## Maven 坐标

```xml
<dependency>
    <groupId>io.github.openlog-io</groupId>
    <artifactId>openlog</artifactId>
    <version>0.0.1</version>
</dependency>
```

当前版本 `0.0.1` 已发布到 [Maven Central](https://central.sonatype.com/artifact/io.github.openlog-io/openlog/0.0.1)。项目已配置 `Release` GitHub Actions workflow；后续推送 `v*` tag 或手动触发 workflow，即可按仓库中受控的 Actions Secrets 完成 Maven Central 发布。

## 快速接入

### 1. 创建宿主声明

```java
package com.example.application;

import io.github.openlogio.openlog.context.OpenLogHostDeclaration;
import io.github.openlogio.openlog.context.TraceIdSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenLogConfiguration {

    @Bean
    public OpenLogHostDeclaration openLogHostDeclaration() {
        return new OpenLogHostDeclaration() {
            @Override
            public Identity identity() {
                return new Identity() {
                    @Override
                    public String applicationName() {
                        return "example-application";
                    }

                    @Override
                    public String datasourceBeanName() {
                        return "dataSource";
                    }

                    @Override
                    public TraceIdSource traceId() {
                        return TraceIdSource.NONE;
                    }
                };
            }
        };
    }
}
```

### 2. 在业务方法上添加注解

`businessType` 是由使用方定义的字符串，不再依赖预置枚举。建议使用稳定、可检索的值，例如 `TRADE_FLOW`。

```java
import io.github.openlogio.openlog.annotation.BusinessKey;
import io.github.openlogio.openlog.annotation.LogAudit;
import io.github.openlogio.openlog.annotation.OperationType;

@LogAudit(
        operationType = OperationType.UPDATE,
        businessType = "TRADE_FLOW",
        description = "Update an order",
        businessKeyName = "Order ID",
        businessKey = @BusinessKey(paths = "#order.id"),
        inputParams = {"#order"},
        outputParams = {"#return"},
        maskInputFields = {"password", "secret"},
        maskOutputFields = {"token"}
)
public Order update(Order order) {
    return orderService.update(order);
}
```

### 3. 创建数据库表

项目提供 MySQL/MariaDB 风格的脚本：

```text
db/ddl.sql
```

该脚本使用 InnoDB、`utf8mb4` 和 `longtext`，不能直接视为其他数据库产品的通用脚本。使用其他数据库时，请根据实际方言改写并完成测试。

表名为：

```text
openlog_audit_logs
```

## 配置

所有配置使用 `openlog` 命名空间：

```yaml
openlog:
  enabled: true
  write-mode: db
  include-packages: com.example.application
  exclude-packages: com.example.application.internal,com.example.application.legacy
  exclude-classes: com.example.application.InternalService
  fallback:
    dir: ./logs
```

| 配置项 | 说明 | 默认值 |
|---|---|---|
| `openlog.enabled` | 是否装配组件；修改后需要重启 | `true` |
| `openlog.write-mode` | `db`、`file` 或 `both` | `db` |
| `openlog.include-packages` | 包名前缀白名单 | 空 |
| `openlog.exclude-packages` | 包名前缀黑名单 | 空 |
| `openlog.exclude-classes` | 全限定类名黑名单 | 空 |
| `openlog.fallback.dir` | 文件通道目录 | `./logs` |

`openlog.write-mode=file` 时不会解析数据源，只写主文件；`db` 模式下数据库写入失败会写入 fallback 文件；`both` 模式会同时写数据库和主文件。

文件名格式如下：

```text
openlog_audit_logs_<yyyyMMdd>.log
openlog_audit_logs_fallback_<yyyyMMdd>.log
```

fallback 文件可能包含原始审计数据，必须由部署环境设置合适的目录权限、轮转策略、清理策略和备份策略。`.gitignore` 不能替代文件系统权限控制。

## 表达式和脱敏

可用变量包括：

- `#参数名`：方法参数；
- `#return`：方法返回值；
- `#exception`：异常对象。

Map 取值示例：

```text
#request.input['orderId']
```

Java Bean 属性示例：

```text
#order.id
```

脱敏配置填写字段名，而不是完整 SpEL：

```java
maskInputFields = {"password", "idCard", "accessToken"}
```

组件不会自动识别所有敏感字段。生产环境必须按照业务数据分类显式配置脱敏，并通过测试确认脱敏覆盖范围。

## 公开 API 包名

```text
io.github.openlogio.openlog
```

自动配置入口为：

```text
io.github.openlogio.openlog.autoconfigure.OpenLogAutoConfiguration
```

## 可靠性和运维责任

部署方负责：

- 数据库表结构、索引和容量规划；
- 审计记录保留、归档和清理；
- 数据库和文件目录访问控制；
- 敏感数据脱敏；
- fallback 文件回灌和失败告警；
- 代理转发头的清理和覆盖；
- 组件故障对业务请求的影响评估。

## 安全问题

请不要在公开 Issue 中提交真实日志、用户数据、访问令牌、密码、私钥或生产配置。安全问题请按照 [SECURITY.md](SECURITY.md) 的说明报告。

## 贡献

请阅读 [CONTRIBUTING.md](CONTRIBUTING.md)。提交修改前至少运行：

```bash
mvn clean test
```

## 许可证

本项目采用 [Apache License 2.0](LICENSE)。
