# [VERIFIED-GOLDEN: windows-portable-apk-builder | 2026-12-20 | DO NOT MODIFY UNLESS TARGETED]
$ErrorActionPreference = "Stop"

$ProjectDir = if ($env:DUALSMS_PROJECT_DIR) { $env:DUALSMS_PROJECT_DIR } else { $PSScriptRoot }
if ([string]::IsNullOrWhiteSpace($ProjectDir) -or -not (Test-Path (Join-Path $ProjectDir "AndroidManifest.xml"))) {
    throw "AndroidManifest.xml not found in ProjectDir: $ProjectDir"
}

$JdkBin = $null
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) {
    $JdkBin = Join-Path $env:JAVA_HOME "bin"
} elseif (Get-Command javac.exe -ErrorAction SilentlyContinue) {
    $JdkBin = Split-Path -Parent (Get-Command javac.exe).Source
} else {
    $JdkCand = Get-ChildItem "C:\Program Files\Microsoft\jdk-*\bin\javac.exe", "C:\Program Files\Eclipse Adoptium\jdk-*\bin\javac.exe" -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
    if ($JdkCand) { $JdkBin = $JdkCand.DirectoryName }
}
if (-not $JdkBin -or -not (Test-Path (Join-Path $JdkBin "javac.exe"))) {
    throw "JDK 17+ (javac.exe) not found. Set JAVA_HOME."
}

$SdkDir = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "$env:LOCALAPPDATA\Android\Sdk" }
if (-not (Test-Path $SdkDir)) {
    throw "Android SDK not found at $SdkDir. Set ANDROID_HOME or ANDROID_SDK_ROOT."
}

$BuildTools = if ($env:ANDROID_BUILD_TOOLS -and (Test-Path $env:ANDROID_BUILD_TOOLS)) {
    $env:ANDROID_BUILD_TOOLS
} else {
    (Get-ChildItem (Join-Path $SdkDir "build-tools") -Directory -ErrorAction SilentlyContinue | Sort-Object { [version](($_.Name -replace '-.*$','')) } | Select-Object -Last 1).FullName
}
$AndroidJar = if ($env:ANDROID_JAR -and (Test-Path $env:ANDROID_JAR)) {
    $env:ANDROID_JAR
} else {
    (Get-ChildItem (Join-Path $SdkDir "platforms") -Directory -Filter "android-3*" -ErrorAction SilentlyContinue | Sort-Object { [int]($_.Name -replace '^android-','') } | Select-Object -Last 1 | ForEach-Object { Join-Path $_.FullName "android.jar" })
}
if (-not $BuildTools -or -not (Test-Path (Join-Path $BuildTools "aapt2.exe"))) { throw "Android build-tools (aapt2.exe) not found under $SdkDir" }
if (-not $AndroidJar -or -not (Test-Path $AndroidJar)) { throw "Android platform jar (android-34+) not found under $SdkDir" }

$ManifestXml = Get-Content -Raw -Encoding UTF8 (Join-Path $ProjectDir "AndroidManifest.xml")
$VerMatch = [regex]::Match($ManifestXml, 'android:versionName="([^"]+)"')
if (-not $VerMatch.Success) { throw "Could not parse android:versionName from AndroidManifest.xml" }
$AppVersion = $VerMatch.Groups[1].Value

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
$Keystore = if ($env:DUALSMS_KEYSTORE_PATH) { $env:DUALSMS_KEYSTORE_PATH } else { "$KeystoreDir\release-signing.jks" }
$KeyAlias = if ($env:DUALSMS_KEY_ALIAS) { $env:DUALSMS_KEY_ALIAS } else { "dualsms" }
$KsPass = if ($env:DUALSMS_KEYSTORE_PASSWORD) { $env:DUALSMS_KEYSTORE_PASSWORD } else { "dualsms123" }
$KeyPass = if ($env:DUALSMS_KEY_PASSWORD) { $env:DUALSMS_KEY_PASSWORD } else { $KsPass }
if ($env:DUALSMS_KEYSTORE_BASE64) {
    [System.IO.File]::WriteAllBytes($Keystore, [Convert]::FromBase64String($env:DUALSMS_KEYSTORE_BASE64))
} elseif (-not (Test-Path $Keystore)) {
    & "$JdkBin\keytool.exe" -genkeypair -v -keystore $Keystore -alias $KeyAlias -keyalg RSA -keysize 2048 -validity 10000 -storepass $KsPass -keypass $KeyPass -dname "CN=DualSmsTimer, OU=Mobile, O=DoanDuy, L=VN, ST=VN, C=VN" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

$FinalApk = "$DistDir\DualSmsTimer-v$AppVersion.apk"
& "$BuildTools\apksigner.bat" sign --ks $Keystore --ks-key-alias $KeyAlias --ks-pass "pass:$KsPass" --key-pass "pass:$KeyPass" --out $FinalApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

& "$BuildTools\apksigner.bat" verify --verbose --print-certs $FinalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

$ApkItem = Get-Item $FinalApk
Write-Output "BUILD SUCCESS: $($ApkItem.FullName) ($($ApkItem.Length) bytes)"
# [/VERIFIED-GOLDEN]
