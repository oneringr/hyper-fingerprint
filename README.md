<p align="center">
  <img src="assets/logo.svg" width="96" height="96" alt="澎湃指纹标志">
</p>

<h1 align="center">澎湃指纹</h1>

<p align="center">
  <strong>直触澎湃</strong><br>
  为小米澎湃系统更换屏下指纹图标的 LSPosed 模块。
</p>

## 关于项目

亮屏锁屏和息屏显示可以分别使用图片、动图或文字。支持实时预览，也可以调节大小、位置、不透明度、描边和发光。

## 界面截图

<p align="center">
  <img src="assets/screenshots/home.jpg" width="31%" alt="首页">
  <img src="assets/screenshots/lockscreen.jpg" width="31%" alt="亮屏编辑页">
  <img src="assets/screenshots/always-on.jpg" width="31%" alt="息屏编辑页">
</p>

## 开始使用

需要支持 API 102 的 LSPosed。已在小米 15 Pro（澎湃 OS 4.0.4.0、Android 17）验证。

1. 从 [GitHub Releases](https://github.com/oneringr/hyper-fingerprint/releases/latest) 下载并安装 APK。
2. 在 LSPosed 中启用「澎湃指纹」，将作用域选为「系统界面」。
3. 首次启用或更新模块后，重启系统界面或重启手机。

## 使用说明

- 到「亮屏」或「息屏」页选择素材并调整效果。点右上角的指纹图标试按，点底栏右侧的勾应用。
- 图片支持 PNG、JPEG、WebP，动图支持 GIF、动态 WebP。单个素材最大 16 MB。可把当前样式同步到另一页。
- 在「设置」中可分别启用亮屏、息屏和应用内指纹验证的自定义图标。应用内指纹验证使用亮屏样式。

## 开源许可

本项目采用 [GNU GPL v3（GPL-3.0-only）](LICENSE)。Miuix 示例代码保留原有版权声明，遵循 [Apache License 2.0](app/src/main/assets/licenses/miuix-apache-2.0.txt)。
