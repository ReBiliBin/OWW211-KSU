# 对 vendored LibADB 的修改

上游：<https://github.com/MuntashirAkon/libadb-android> tag `3.1.1`，Apache-2.0。

只改了协议层，用来支持 **USB OTG**（上游只支持 TCP/TLS）。

## 1. `AdbConnection.java`

- 新增字段 `mExtraCloseable`，并允许 `mSocket` 为 null（非 socket 传输）。
- 新增构造函数：

```java
public AdbConnection(String host, int port, KeyPair keyPair, int api,
                     InputStream inputStream, OutputStream outputStream,
                     Closeable closeable)
```

  用调用方提供的字节流（本项目的 USB bulk 端点）代替 socket。
- `isConnected()` 在无 socket 时返回 `mConnectionEstablished`。
- `close()` 在无 socket 时关闭 `mExtraCloseable`。
- 原四参构造函数由 private 改为 public（供手机端直接构造）。

## 2. `KeyPair.java`

- `class KeyPair` → `public class KeyPair`，供手机端构造认证对象。

## 升级方式

上游发新版时，重新 vendor 后把上面两处改动重新应用即可；协议逻辑本身没有改动。
