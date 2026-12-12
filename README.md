<p align="center">
  <img src="assets/logo.svg" width="96" height="96" alt="澎湃指纹标志">
</p>

<h1 align="center">澎湃指纹</h1>

<p align="center">
  <strong>直触澎湃</strong><br>
  用 LSPosed 自定义小米澎湃系统的屏下指纹图标和按压动效。
</p>

## 关于项目

息屏、亮屏和应用内验证可以分别设置指纹样式。图标支持图片、动图和文字，还可以沿轮廓添加描边和发光。按压动效可放在图标上方或下方，松手即停。

## 界面截图

<p align="center">
  <img src="assets/screenshots/home.jpg" width="31%" alt="首页的模块状态">
  <img src="assets/screenshots/always-on.jpg" width="31%" alt="息屏指纹的纯黑背景预览">
  <img src="assets/screenshots/lockscreen.jpg" width="31%" alt="亮屏指纹与锁屏壁纸预览">
</p>
<p align="center">
  <img src="assets/screenshots/app.jpg" width="31%" alt="应用内验证的文字图标草稿">
  <img src="assets/screenshots/animation.jpg" width="31%" alt="自定义按压动效和图层">
  <img src="assets/screenshots/settings.jpg" width="31%" alt="总开关、安全模式和配置复杂度">
</p>

## 开始使用

需要基于 Android 14 或更高版本的澎湃系统，以及支持 API 102 的 LSPosed。已在小米 15 Pro（澎湃 OS 4.0.4.0、Android 17）上验证。

1. 从 [GitHub Releases](https://github.com/oneringr/hyper-fingerprint/releases/latest) 下载安装包。64 位 ARM 手机选 `arm64-v8a`，不确定时选 `universal`。
2. 安装后，在 LSPosed 中启用「澎湃指纹」，勾选作用域「系统界面」。
3. 首次启用或更新模块后，重启系统界面或手机。也可以授予模块 Root 权限，点首页右上角的重启按钮。

## 使用说明

在「设置」里选择配置复杂度。首次安装默认使用「标准」，截图展示的是「详细」模式。

| 模式 | 指纹图标 | 按压动效 |
| --- | --- | --- |
| 简单 | 三个场景共用亮屏图标 | 沿用系统动效，隐藏「动画」页 |
| 标准 | 息屏单独设置，亮屏和应用共用 | 共用亮屏动效，应用内动效可单独开启 |
| 详细 | 三个场景分别设置 | 三个场景分别设置 |

1. 在「指纹」里选图标类型。拖动滑杆调整大小、位置和不透明度，或点参数行直接输入数值。顶部会实时显示效果。
2. 在「动画」里选择「跟随系统」「关闭动效」或「自定义动效」。自定义动效可使用静态图片或动图。
3. 点右上角的指纹图标试按，满意后点底栏右侧的勾应用。用「同步到…」复制样式后，在目标分类点勾生效。

支持 PNG、JPEG、WebP、GIF 和动态 WebP。单个素材最大 16 MB，动图最多 900 帧。

系统界面在 5 分钟内连续崩溃 3 次，模块会自动开启「安全模式」，暂停替换图标和动效。可在「设置」中关闭安全模式，恢复原有配置。

## 开源许可

本项目采用 [GNU GPL v3（GPL-3.0-only）](LICENSE)。Miuix 示例代码保留原有版权声明，遵循 [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0)。
