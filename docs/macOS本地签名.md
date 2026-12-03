# macOS 本地签名

同一台 Mac 上反复更新 IEY 时，持续使用同一张代码签名证书。应用身份由 `studio.iey.music` 和签名证书共同确定。重新生成同名证书会改变身份。

**本地自签名无法保证跨版本继承钥匙串授权。** 1.0.13 升级到 1.0.14 时，两版的指定要求相同，均无 Team ID。实机的 `securityd` 日志记录了 `ACL partition mismatch`，钥匙串使用的客户端分区为 `cdhash`。重新打包后这个值会变化，因此系统仍可能再次请求授权。

排查时分别验证同一安装包退出后重开、替换为新构建后重开。只核对签名和系统授权判定，无需导出账号内容。若同一安装包也反复提示，需另外检查登录钥匙串锁定状态和该条目的访问控制。

## Mac 账号恢复

从 1.0.15 开始，默认将网易云登录状态保存在 `~/Library/Application Support/studio.iey/account/session`。账号目录权限为 0700，文件权限为 0600。文件包含可用于登录的 Cookie，未额外加密，不要放入日志或共享备份。应用启动时向网易云校验，退出账号时删除当前存储中的登录状态。

从旧版升级后重新登录一次。默认模式不会读取、迁移或删除旧钥匙串条目。之后更新应用时保留数据目录即可。

开发时仍可通过 JVM 参数 `-Diey.useKeychain=true` 选择原来的钥匙串模式。两种存储互相独立，切换前如需清除原模式的登录状态，请先在原模式退出账号。

## 本机配置

在「钥匙串访问」中创建或选择一张带私钥的代码签名证书。自用开发版可以使用自签名证书。私钥留在登录钥匙串中。

将证书的 SHA-1 指纹去掉冒号和空格，写入未纳入版本控制的 `app/local.properties`。保留文件中已有的其他设置。

```properties
ieyLocalSigningFingerprint=替换为40位十六进制指纹
```

运行 `sh scripts/package-trial.sh`。首次签名时，系统可能询问是否允许 Apple 的 `codesign` 使用该私钥。此签名授权与网易云账号恢复独立。

## 验证更新

在 `app` 目录运行以下命令。

```sh
app=composeApp/build/compose/binaries/main/app/IEY.app
codesign --verify --deep --strict "$app"
codesign -dr - "$app"
```

不同版本的第二条命令应显示相同的 `identifier` 和 `certificate leaf`。如果只显示 `cdhash`，检查本机配置。打包脚本还会比对 DMG 内外的签名要求。

配置了 `ieyMacSigningIdentity` 时，优先走 Compose 原有的正式签名流程。两项都未配置时保留默认构建行为。
