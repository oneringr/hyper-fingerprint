# 澎湃指纹

这是一个为澎湃系统更换屏下指纹提示图标的 LSPosed 模块。首版适配小米 15 Pro、澎湃 OS 4.0.4.0、Android 17。需要支持 API 102 的 LSPosed。

## 使用

1. 安装签名 APK。在 LSPosed 中启用「澎湃指纹」，作用域选「系统界面」。首次启用或覆盖安装后重启 SystemUI 或手机。
2. 打开「澎湃指纹」。从底栏进入「亮屏」或「息屏」，分别选择素材。预览卡片内的实线标出原始图标大小。点右上角的指纹图标可打开系统指纹提示并试按。
3. 点「同步到息屏」或「同步到亮屏」可复制当前样式。到目标页点底栏右侧的勾后生效。
4. 在「设置」中可单独开关亮屏锁屏、息屏显示和应用内指纹验证。开关默认开启。应用内验证使用亮屏样式。

静态图支持 PNG、JPG 和 WebP。动图支持 GIF 和动态 WebP。单个素材上限 16 MB。图片和动图可在原始图标可见大小的 25%–300% 间调整。亮屏动图循环，息屏动图播一遍后回到首帧。文字可调字号，并用选色盘调整颜色。

亮屏和息屏可分别调节不透明度。左右和上下偏移范围为 −96 至 +96 dp。手指按下时，自定义图标和系统识别动画一起显示。

边框和发光沿素材的透明轮廓或文字字形显示。完全不透明的图片按原图显示。编辑页实时预览，点底栏右侧的勾后在后台生成缓存，锁屏和息屏直接播放缓存。

关闭场景开关会显示系统图标，并保留保存过的样式。「恢复默认」清除该场景的自定义样式。

## 构建

使用 JDK 21、Android SDK 37.2、NDK 27.3.13750724 和仓库内的 Gradle Wrapper。签名目录可通过环境变量 `HYPER_FINGERPRINT_SIGNING_DIR` 指定，目录包含 `sign-key.jks` 和 `config.txt`。

~~~powershell
.\gradlew.bat :app:assembleRelease :app:lintRelease
~~~

签名 APK 位于 `app/build/outputs/apk/release/app-release.apk`。

## 发布

更新 `app/build.gradle.kts` 中的 `versionName` 和 `versionCode`，提交并推送 `main`。为同一提交创建带更新说明的版本标签，标签名为 `v` 加 `versionName`。

~~~powershell
git tag -a v1.2.3 -m "本版更新说明"
git push origin v1.2.3
~~~

GitHub Actions 会编译、签名并检查 APK。通过后，使用标签里的说明创建 Release，上传 `HyperFingerprint-<版本>.apk`。标签和 APK 内的版本必须一致。

标签已推送且尚未发布时，也可运行 `gh workflow run release.yml --ref main -f tag=v1.2.3`。构建使用标签指向的源码。
