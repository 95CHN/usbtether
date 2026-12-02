<#
  USB 网络共享 —— 纯手工构建脚本（aapt2 + javac + d8 + zipalign + apksigner）
  不依赖 Gradle / Android Studio，构建产物为可安装的已签名 APK。
#>
param(
    [switch]$SkipSign,
    [switch]$Clean
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

$Root      = $PSScriptRoot
$Sdk       = 'C:\toolchain\sdk'
$BuildTools = Join-Path $Sdk 'build-tools\34.0.0'
$Platform  = Join-Path $Sdk 'platforms\android-34\android.jar'
$JdkHome   = 'C:\toolchain\jdk\jdk-17.0.21.1+2'
$JavaExe   = Join-Path $JdkHome 'bin\java.exe'
$BuildDir  = Join-Path $Root 'build'
$SrcDir    = Join-Path $Root 'src'
$ResDir    = Join-Path $Root 'res'
$GenDir    = Join-Path $BuildDir 'gen'
$ClassesDir = Join-Path $BuildDir 'classes'
$DexDir    = Join-Path $BuildDir 'dex'
$Keystore  = Join-Path $Root 'sign\usbtether.p12'
$StorePass = 'usbtether2026'
$Alias     = 'usbtether'
$AppName   = 'usbtether'

$Aapt2     = Join-Path $BuildTools 'aapt2.exe'
$D8        = Join-Path $BuildTools 'd8.bat'
$ZipAlign  = Join-Path $BuildTools 'zipalign.exe'
$ApkSigner = Join-Path $BuildTools 'apksigner.bat'
$KeyTool   = Join-Path $JdkHome 'bin\keytool.exe'

$env:JAVA_HOME = $JdkHome
$env:PATH = (Join-Path $JdkHome 'bin') + ';' + $env:PATH

foreach ($t in @($Aapt2, $D8, $ZipAlign, $ApkSigner, $Platform, $JavaExe)) {
    if (-not (Test-Path $t)) { throw "缺少构建工具: $t" }
}

if ($Clean -and (Test-Path $BuildDir)) { Remove-Item -Recurse -Force $BuildDir }
New-Item -ItemType Directory -Force -Path $GenDir, $ClassesDir, $DexDir | Out-Null

function Step($msg) { Write-Host "==> $msg" -ForegroundColor Cyan }

# ---------- 1. 资源编译 ----------
Step 'aapt2 compile (res -> flat zip)'
$ResZip = Join-Path $BuildDir 'res.zip'
if (Test-Path $ResZip) { Remove-Item -Force $ResZip }
& $Aapt2 compile --dir $ResDir -o $ResZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile 失败' }

# ---------- 2. 资源链接（生成 R.java + 基础 APK） ----------
Step 'aapt2 link (manifest + res -> base apk + R.java)'
$BaseApk = Join-Path $BuildDir 'app-base.apk'
if (Test-Path $BaseApk) { Remove-Item -Force $BaseApk }
if (Test-Path $GenDir) { Remove-Item -Recurse -Force $GenDir }
New-Item -ItemType Directory -Force -Path $GenDir | Out-Null
& $Aapt2 link -o $BaseApk -I $Platform --manifest (Join-Path $Root 'AndroidManifest.xml') --java $GenDir -R $ResZip --min-sdk-version 26 --target-sdk-version 34 --version-code 1 --version-name '1.0.0' --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link 失败' }

# ---------- 3. 编译 Java ----------
Step 'javac (source -> .class)'
$javaFiles = @()
$javaFiles += Get-ChildItem -Path (Join-Path $SrcDir 'com') -Recurse -File -Filter *.java | Select-Object -ExpandProperty FullName
$javaFiles += Get-ChildItem -Path $GenDir -Recurse -File -Filter *.java | Select-Object -ExpandProperty FullName
if ($javaFiles.Count -eq 0) { throw '没有找到 Java 源文件' }
$argFile = Join-Path $BuildDir 'javac.args'
$javaFiles | ForEach-Object { '"{0}"' -f ($_ -replace '\\', '/') } | Set-Content -Path $argFile -Encoding UTF8
& (Join-Path $JdkHome 'bin\javac.exe') --release 8 -encoding UTF-8 -classpath $Platform -d $ClassesDir "@$argFile"
if ($LASTEXITCODE -ne 0) { throw 'javac 失败' }

# ---------- 4. d8 生成 dex ----------
Step 'd8 (classes -> classes.dex)'
$classFiles = Get-ChildItem -Path $ClassesDir -Recurse -File -Filter *.class | Select-Object -ExpandProperty FullName
if ($classFiles.Count -eq 0) { throw '没有编译产物' }
& $D8 --release --min-api 26 --lib $Platform --output $DexDir @classFiles
if ($LASTEXITCODE -ne 0) { throw 'd8 失败' }

# ---------- 5. 组装 APK ----------
Step 'pack (base apk + classes.dex)'
$UnsignedApk = Join-Path $BuildDir 'app-unsigned.apk'
if (Test-Path $UnsignedApk) { Remove-Item -Force $UnsignedApk }
$packScript = Join-Path $BuildDir 'pack.py'
@'
import sys, zipfile, os
base, dex, out = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(base, 'r') as zin:
    entries = zin.infolist()
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as zout:
        for info in entries:
            data = zin.read(info.filename)
            zi = zipfile.ZipInfo(info.filename, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            zout.writestr(zi, data)
        zi = zipfile.ZipInfo('classes.dex', date_time=(2026,1,1,0,0,0))
        zi.compress_type = zipfile.ZIP_DEFLATED
        zi.external_attr = 0o644 << 16
        with open(dex, 'rb') as f:
            zout.writestr(zi, f.read())
print('packed ->', out)
'@ | Set-Content -Path $packScript -Encoding UTF8
& 'C:\Python314\python.exe' $packScript $BaseApk (Join-Path $DexDir 'classes.dex') $UnsignedApk
if ($LASTEXITCODE -ne 0) { throw '打包 APK 失败' }

# ---------- 6. zipalign ----------
Step 'zipalign'
$AlignedApk = Join-Path $BuildDir 'app-aligned.apk'
if (Test-Path $AlignedApk) { Remove-Item -Force $AlignedApk }
& $ZipAlign -f -p 4 $UnsignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw 'zipalign 失败' }

if ($SkipSign) {
    Step "跳过签名，产物: $AlignedApk"
    return
}

# ---------- 7. 签名 ----------
Step 'apksigner'
$OutApk = Join-Path $Root "$AppName-release.apk"
if (-not (Test-Path $Keystore)) {
    New-Item -ItemType Directory -Force -Path (Split-Path $Keystore) | Out-Null
    & $KeyTool -genkeypair -keystore $Keystore -storetype PKCS12 -alias $Alias -keyalg RSA -keysize 2048 -validity 10000 -storepass $StorePass -keypass $StorePass -dname 'CN=USB Tether, O=Local, C=CN'
    if ($LASTEXITCODE -ne 0) { throw '生成签名失败' }
}
if (Test-Path $OutApk) { Remove-Item -Force $OutApk }
& $ApkSigner sign --ks $Keystore --ks-pass "pass:$StorePass" --key-pass "pass:$StorePass" --ks-key-alias $Alias --out $OutApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign 失败' }

Step 'verify'
& $ApkSigner verify --verbose $OutApk | Select-Object -First 8
$size = [math]::Round((Get-Item $OutApk).Length / 1KB, 1)
Step "构建完成: $OutApk ($size KB)"

