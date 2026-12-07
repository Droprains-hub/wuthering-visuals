# 参与贡献

使用 JDK 17 或 21 和 Android SDK 36。修改配置写入逻辑时，请通过 Root 或 Shizuku 保留对游戏目录的访问，并用 `app/config-source/presets/` 中的占位预设验证写入结果。

提交前运行单元测试与 Lint。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug
```

请在 Pull Request 中描述修改、影响范围和验证方式。涉及界面、权限或游戏配置时，尽量覆盖已授权和未授权场景，以及手机和平板布局。共享日志或截图前请移除设备标识、账号、私有服务地址和用户数据。
