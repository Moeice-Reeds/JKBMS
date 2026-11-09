# ============================================================
#  JK BMS 调试 APP - 一键构建脚本
#  用法：在 PowerShell 里执行  .\build.ps1
#  依赖：C:\Users\user\android-dev 下的 JDK17 + Android SDK
# ============================================================

# 注意：不能用 Stop —— javac 的 deprecation 警告会走 stderr，被当成致命错误
$ErrorActionPreference = "Continue"

$Proj     = $PSScriptRoot
$DevRoot  = "C:\Users\user\android-dev"
$Jdk      = "$DevRoot\jdk17"
$Sdk      = "$DevRoot\sdk"
$Bt       = "$Sdk\build-tools\34.0.0"
$Plat     = "$Sdk\platforms\android-34\android.jar"
$Keystore = "$DevRoot\debug.keystore"
$Out      = "$Proj\build"

$env:JAVA_HOME = $Jdk
$env:PATH = "$Jdk\bin;$env:PATH"

Write-Host "=== 1/6 清理" -ForegroundColor Cyan
if (Test-Path $Out) { Remove-Item $Out -Recurse -Force }
New-Item -ItemType Directory -Force $Out | Out-Null

Write-Host "=== 2/6 aapt2 链接资源" -ForegroundColor Cyan
# aapt2 是两阶段：先 compile 资源目录 -> .zip，再 link 时作为位置参数传入。
# 注意：aapt2 不认含中文的路径（会报"系统找不到指定的文件"），
# 所以先把 res 复制到纯 ASCII 的临时目录再编译。
$resZip = "$Out\res.zip"
if (Test-Path "$Proj\res") {
    $resTmp = Join-Path $env:TEMP "jkbms_res_asdf"
    Remove-Item $resTmp -Recurse -Force -ErrorAction SilentlyContinue
    Copy-Item "$Proj\res" $resTmp -Recurse -Force
    & "$Bt\aapt2.exe" compile --dir $resTmp -o $resZip 2>&1 | Out-Null
    Remove-Item $resTmp -Recurse -Force -ErrorAction SilentlyContinue
    if (-not (Test-Path $resZip)) { Write-Host "aapt2 compile 失败" -ForegroundColor Red; exit 1 }
    & "$Bt\aapt2.exe" link -o "$Out\base.apk" -I $Plat `
        --manifest "$Proj\AndroidManifest.xml" `
        $resZip `
        --min-sdk-version 24 --target-sdk-version 33 2>&1 | Out-Null
} else {
    & "$Bt\aapt2.exe" link -o "$Out\base.apk" -I $Plat `
        --manifest "$Proj\AndroidManifest.xml" `
        --min-sdk-version 24 --target-sdk-version 33 2>&1 | Out-Null
}
if (-not (Test-Path "$Out\base.apk")) { Write-Host "aapt2 link 失败" -ForegroundColor Red; exit 1 }

Write-Host "=== 3/6 javac 编译" -ForegroundColor Cyan
New-Item -ItemType Directory -Force "$Out\classes" | Out-Null
$srcs = Get-ChildItem "$Proj\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
# 必须 -encoding UTF-8（源码含中文）；必须 -source 8（-source 17 不接受 -bootclasspath）
& "$Jdk\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 `
    -bootclasspath $Plat -classpath $Plat -d "$Out\classes" $srcs 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "javac 编译失败" -ForegroundColor Red; exit 1 }
$n = (Get-ChildItem "$Out\classes" -Recurse -Filter *.class).Count
Write-Host "    class 文件 $n 个"

Write-Host "=== 4/6 d8 转 dex" -ForegroundColor Cyan
& "$Bt\d8.bat" --lib $Plat --min-api 24 --output $Out `
    (Get-ChildItem "$Out\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }) 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0 -or -not (Test-Path "$Out\classes.dex")) { Write-Host "d8 失败" -ForegroundColor Red; exit 1 }

Write-Host "=== 5/6 打包 + 对齐" -ForegroundColor Cyan
# 关键：必须在目标目录内用相对路径，否则 APK 里 entry 名带绝对路径，装上必闪退
Push-Location $Out
& "$Bt\aapt.exe" add "$Out\base.apk" "classes.dex" 2>&1 | Out-Null
Pop-Location
& "$Bt\zipalign.exe" -f 4 "$Out\base.apk" "$Out\aligned.apk" 2>&1 | Out-Null

Write-Host "=== 6/6 签名" -ForegroundColor Cyan
Remove-Item "$Proj\JkBmsTest.apk" -Force -ErrorAction SilentlyContinue
& "$Bt\apksigner.bat" sign --ks $Keystore --ks-pass pass:android `
    --key-pass pass:android --ks-key-alias androiddebugkey `
    --out "$Proj\JkBmsTest.apk" "$Out\aligned.apk" 2>&1 | Out-Null

if (-not (Test-Path "$Proj\JkBmsTest.apk")) { Write-Host "签名失败" -ForegroundColor Red; exit 1 }

$size = [math]::Round((Get-Item "$Proj\JkBmsTest.apk").Length / 1KB, 1)
Write-Host ""
Write-Host "构建完成 -> $Proj\JkBmsTest.apk  ($size KB)" -ForegroundColor Green
Write-Host ""
Write-Host "安装到手机（需先连 USB 并授权调试）:" -ForegroundColor Yellow
Write-Host ('  "' + $Sdk + '\platform-tools\adb.exe" install -r "' + $Proj + '\JkBmsTest.apk"')