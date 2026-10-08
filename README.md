<p align="center">
  <img src="branding/icon-512.png" width="128" alt="NexBox 山猫面具图标">
</p>

<h1 align="center">NexBox</h1>

<p align="center">Android 应用虚拟化沙盒 · <a href="README_EN.md">English</a></p>

## 主要功能

- 应用克隆
- 分组管理
- Xposed 模块
- 设备模拟
- SIM 模拟
- 虚拟定位
- 共享相册
- 应用冷冻

## 待实现

- 谷歌服务

## 构建与签名

使用 JDK 21。Debug 与 Release 共用持久化 PKCS12 密钥，证书必须匹配[公开 SHA-256 指纹](gradle/signing-certificate.sha256)。缺少密钥、凭据错误或指纹不符时构建配置直接失败，不回退 Android Debug 签名。私钥和密码不随源码提供。

本地通过环境变量或已忽略的 `local.properties` 配置 `NEXBOX_KEYSTORE_PATH`、`NEXBOX_KEYSTORE_PASSWORD`、`NEXBOX_KEY_ALIAS`、`NEXBOX_KEY_PASSWORD`；环境变量优先，密钥相对路径以仓库根目录为准。

GitHub Actions 使用仓库 Secrets：`NEXBOX_KEYSTORE_BASE64`（同一 PKCS12 文件的 Base64）、`NEXBOX_KEYSTORE_PASSWORD`、`NEXBOX_KEY_ALIAS`、`NEXBOX_KEY_PASSWORD`。工作流仍为手动触发、仅构建 Release，且逐包核对固定证书指纹。

同签名不改变 Debug/Release 的调试能力与安全边界，也不代表功能已验证。旧签名安装不能直接覆盖升级，切勿为安装新包直接卸载含重要数据的旧版本。

## 许可与致谢

项目许可证见 [LICENSE](LICENSE)。仅供学习、研究与个人合规使用，不得侵犯他人权益。

感谢以下项目与贡献者的工作与启发：

- [Blacks-BlackBox / Black00Z](https://github.com/Black00Z/Blacks-BlackBox)、[NewBlackbox / ALEX5402](https://github.com/ALEX5402/NewBlackbox)
- [VirtualApp / asLody](https://github.com/asLody/VirtualApp)、[VirtualAPK / didi](https://github.com/didi/VirtualAPK)
- [Dobby / jmpews](https://github.com/jmpews/Dobby)、[xDL / hexhacking](https://github.com/hexhacking/xDL)
- [BlackReflection / CodingGay](https://github.com/CodingGay/BlackReflection)、[FreeReflection / tiann](https://github.com/tiann/FreeReflection)
- [HookEuicc / Unicorn369](https://github.com/Unicorn369/HookEuicc)
- [Miuix / compose-miuix-ui](https://github.com/compose-miuix-ui/miuix)
- [AndroidLiquidGlass / Kyant0](https://github.com/Kyant0/AndroidLiquidGlass)
