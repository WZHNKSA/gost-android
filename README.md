# gost-Android

## 项目来源

本仓库 [WZHNKSA/gost-android](https://github.com/WZHNKSA/gost-android) 是基于原始 Android 客户端 [wuzhengmao/gost-android](https://github.com/wuzhengmao/gost-android) 的**二次开发版本**，不是原项目的官方发布版。感谢原作者和贡献者。客户端调用的 GOST 内核来自独立项目 [go-gost/gost](https://github.com/go-gost/gost)。

本次修改集中在 Android 客户端：按启动配置查看日志，限制控制台缓存和刷新频率，按需读取文件日志，并支持手动构建 Debug APK。没有替换 GOST 内核。

- **获取测试 APK：**进入本仓库 **Actions → Debug APK → Run workflow**。构建成功后，在该次运行的 **Artifacts** 中下载 `gost-debug-apks`。
- **本地编译与配置迁移：**见[二次开发说明](DEVELOPMENT-ZH.md)。

简体中文 | [English](README_en.md)

<div style="display:inline-block">
<img src="./image/image1.jpg" alt="image1.jpg" width="200">
<img src="./image/image2.jpg" alt="image2.jpg" width="200">
</div>

## 编译方法

如果您想自定义gost内核，可以通过Github Actions或通过Android Studio编译

### 通过Github Actions编译

1. 将您的apk签名密钥文件转为base64，以下为Linux示例
```shell
base64 -w 0 keystore.jks > keystore.jks.base64
```
2. fork本项目
3. 转到Github项目的此页面：Settings > Secrets and variables > Actions > Repository secrets
4. 添加以下四个环境变量：
```KEY_ALIAS``` ```KEY_PASSWORD``` ```STORE_FILE``` ```STORE_PASSWORD```  
其中```STORE_FILE```的内容为步骤1的base64，其他环境变量内容请根据您的密钥文件自行填写
5. `git tag v1.0.0 && git push origin v1.0.0` 提交自动触发编译

### 通过Android Studio编译

1. 在项目根目录创建apk签名密钥设置文件```keystore.properties```，内容参考同级的```keystore.example.properties```
2. 使用Android Studio进行编译打包

## 常见问题
### 项目的gost内核(libgost.so)是怎么来的？
直接从[gost](https://github.com/go-gost/gost/releases)里把对应ABI的Linux版本压缩包解压之后重命名gost为libgost.so  
项目不是在代码里调用so中的方法，而是把so作为一个可执行文件，然后通过shell去执行对应的命令  
因为Golang的零依赖特性，所以可以直接在Android里通过shell运行可执行文件

### 开机自启与后台保活
按照原生Android规范设计，如有问题请在系统设置内允许开机自启/后台运行相关选项