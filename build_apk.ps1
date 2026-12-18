$ErrorActionPreference = "Stop"

$ProjectDir = "C:\Users\admin\.gemini\antigravity\scratch\sms-dual-scheduler"
$JdkBin = "C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot\bin"
$SdkDir = "$env:LOCALAPPDATA\Android\Sdk"
$BuildTools = "$SdkDir\build-tools\36.0.0"
$AndroidJar = "$SdkDir\platforms\android-36\android.jar"

$BuildDir = "$ProjectDir\build"
$ClassesDir = "$BuildDir\classes"
$DexDir = "$BuildDir\dex"
$TestClassesDir = "$BuildDir\test-classes"
$DistDir = "$ProjectDir\dist"

if (Test-Path $BuildDir) { Remove-Item -Recurse -Force $BuildDir }
New-Item -ItemType Directory -Force -Path $ClassesDir, $DexDir, $TestClassesDir, $DistDir | Out-Null

Write-Output "[1/6] Compiling Android Java sources..."
$JavaFiles = Get-ChildItem -Path "$ProjectDir\src" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& "$JdkBin\javac.exe" -encoding UTF-8 --release 11 -cp $AndroidJar -d $ClassesDir $JavaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Output "[2/6] Compiling & running Automated Lab Test Suite..."
& "$JdkBin\javac.exe" -encoding UTF-8 --release 11 -cp "$AndroidJar;$ClassesDir" -d $TestClassesDir "$ProjectDir\test\com\doanduy\dualsms\SchedulerLogicTest.java"
if ($LASTEXITCODE -ne 0) { throw "test javac failed" }
& "$JdkBin\java.exe" -cp "$ClassesDir;$TestClassesDir;$AndroidJar" com.doanduy.dualsms.SchedulerLogicTest
if ($LASTEXITCODE -ne 0) { throw "Lab unit tests failed" }

Write-Output "[3/6] Packaging AndroidManifest.xml with aapt2..."
$UnalignedApk = "$BuildDir\unsigned-unaligned.apk"
& "$BuildTools\aapt2.exe" link -o $UnalignedApk -I $AndroidJar --manifest "$ProjectDir\AndroidManifest.xml"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Output "[4/6] Converting bytecode to classes.dex with D8..."
$ClassFiles = Get-ChildItem -Path $ClassesDir -Recurse -Filter "*.class" | ForEach-Object { $_.FullName }
& "$BuildTools\d8.bat" --min-api 33 --lib $AndroidJar --output $DexDir $ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

& "$JdkBin\jar.exe" -uf $UnalignedApk -C $DexDir classes.dex
if ($LASTEXITCODE -ne 0) { throw "jar -uf classes.dex failed" }

Write-Output "[5/6] Aligning APK with zipalign (4-byte boundary)..."
$AlignedApk = "$BuildDir\unsigned-aligned.apk"
& "$BuildTools\zipalign.exe" -f -p 4 $UnalignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Output "[6/6] Signing & verifying APK (v1 + v2 + v3 schemes)..."
$KeystoreDir = "$ProjectDir\keystore"
New-Item -ItemType Directory -Force -Path $KeystoreDir | Out-Null
$Keystore = "$KeystoreDir\release-signing.jks"
if (-not (Test-Path $Keystore)) {
    & "$JdkBin\keytool.exe" -genkeypair -v -keystore $Keystore -alias dualsms -keyalg RSA -keysize 2048 -validity 10000 -storepass dualsms123 -keypass dualsms123 -dname "CN=DualSmsTimer, OU=Mobile, O=DoanDuy, L=VN, ST=VN, C=VN" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

$FinalApk = "$DistDir\DualSmsTimer-v2.0.0.apk"
& "$BuildTools\apksigner.bat" sign --ks $Keystore --ks-key-alias dualsms --ks-pass pass:dualsms123 --key-pass pass:dualsms123 --out $FinalApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

& "$BuildTools\apksigner.bat" verify --verbose --print-certs $FinalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

$ApkItem = Get-Item $FinalApk
Write-Output "BUILD SUCCESS: $($ApkItem.FullName) ($($ApkItem.Length) bytes)"
