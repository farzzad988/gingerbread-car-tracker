<#
.SYNOPSIS
    Reproducible Windows PowerShell build script for Gingerbread Car Tracker (Android 2.3, API 9-10).
    Produces a zipaligned, v1 JAR-signed (SHA1withRSA + SHA-1) APK with DEX v035 bytecode.
#>

$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$BuildDir = Join-Path $RootDir "build"
$GenDir = Join-Path $BuildDir "gen"
$ObjDir = Join-Path $BuildDir "obj"
$DexDir = Join-Path $BuildDir "dex"
$OutputApk = if ($env:OUTPUT_APK) { $env:OUTPUT_APK } else { Join-Path $BuildDir "gingerbread-car-tracker.apk" }

Write-Host "=== Gingerbread Car Tracker Build (API 9-10) ==="

# 1. Locate Android SDK
$SdkDir = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { $null }
if (-not $SdkDir -or -not (Test-Path $SdkDir)) {
    $candidates = @(
        (Join-Path $env:LOCALAPPDATA "Android\Sdk"),
        "C:\Android\Sdk",
        "C:\Program Files (x86)\Android\android-sdk"
    )
    foreach ($c in $candidates) {
        if ($c -and (Test-Path $c)) { $SdkDir = $c; break }
    }
}
if (-not $SdkDir -or -not (Test-Path $SdkDir)) {
    throw "Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT."
}
Write-Host "Android SDK: $SdkDir"

# 2. Locate android.jar (API 10 preferred, API 9 supported)
$PreferredApi = if ($env:ANDROID_PLATFORM_API) { $env:ANDROID_PLATFORM_API } else { "10" }
$AndroidJar = $null
foreach ($api in @($PreferredApi, "10", "9")) {
    $jar = Join-Path $SdkDir "platforms\android-$api\android.jar"
    if (Test-Path $jar) { $AndroidJar = $jar; break }
}
if (-not $AndroidJar) {
    throw "Android 2.3 platform android.jar (API 9 or 10) not found. Install via: sdkmanager `"platforms;android-10`""
}
Write-Host "Platform JAR: $AndroidJar"

# 3. Locate build-tools (prefer newest containing classic aapt)
$BtDir = $env:BUILD_TOOLS_DIR
if (-not $BtDir) {
    $btRoot = Join-Path $SdkDir "build-tools"
    if (Test-Path $btRoot) {
        $dirs = Get-ChildItem -Directory $btRoot | Sort-Object Name -Descending
        foreach ($d in $dirs) {
            if (Test-Path (Join-Path $d.FullName "aapt.exe")) { $BtDir = $d.FullName; break }
        }
        if (-not $BtDir) {
            foreach ($d in $dirs) {
                if (Test-Path (Join-Path $d.FullName "aapt2.exe")) { $BtDir = $d.FullName; break }
            }
        }
    }
}
if (-not $BtDir -or -not (Test-Path $BtDir)) {
    throw "Android build-tools not found under $SdkDir\build-tools. Install via: sdkmanager `"build-tools;34.0.0`""
}
Write-Host "Build-Tools: $BtDir"

$Aapt = Join-Path $BtDir "aapt.exe"
$Aapt2 = Join-Path $BtDir "aapt2.exe"
$D8 = Join-Path $BtDir "d8.bat"
$Dx = Join-Path $BtDir "dx.bat"
$Zipalign = Join-Path $BtDir "zipalign.exe"
$Apksigner = Join-Path $BtDir "apksigner.bat"

if (-not (Test-Path $Zipalign)) { throw "zipalign.exe not found in $BtDir" }

# 4. Detect javac version
$JavacVer = (& javac -version 2>&1) | Out-String
Write-Host "Compiler: $($JavacVer.Trim())"
$JavacSource = "1.7"
$JavacTarget = "1.7"
if ($JavacVer -match "javac\s+(\d+)") {
    $major = [int]$Matches[1]
    if ($major -ge 20) {
        $JavacSource = "1.8"
        $JavacTarget = "1.8"
    }
}
Write-Host "Java bytecode target: -source $JavacSource -target $JavacTarget"

# 5. Clean directories
foreach ($d in @($GenDir, $ObjDir, $DexDir)) {
    if (Test-Path $d) { Remove-Item -Recurse -Force $d }
    New-Item -ItemType Directory -Force -Path $d | Out-Null
}
$UnalignedApk = Join-Path $BuildDir "app-unaligned.apk"
$AlignedApk = Join-Path $BuildDir "app-aligned.apk"
foreach ($f in @($UnalignedApk, $AlignedApk, $OutputApk)) {
    if (Test-Path $f) { Remove-Item -Force $f }
}

# 6. Compile resources
if (Test-Path $Aapt) {
    Write-Host "[1/5] Compiling resources with aapt..."
    & $Aapt package -f -m -J $GenDir -M (Join-Path $RootDir "AndroidManifest.xml") -S (Join-Path $RootDir "res") -I $AndroidJar -F $UnalignedApk
    if ($LASTEXITCODE -ne 0) { throw "aapt failed" }
} elseif (Test-Path $Aapt2) {
    Write-Host "[1/5] Compiling resources with aapt2..."
    $FlatZip = Join-Path $BuildDir "res.flata"
    & $Aapt2 compile --dir (Join-Path $RootDir "res") -o $FlatZip
    if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
    & $Aapt2 link --min-sdk-version 9 --target-sdk-version 10 -I $AndroidJar --manifest (Join-Path $RootDir "AndroidManifest.xml") --java $GenDir -o $UnalignedApk $FlatZip
    if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }
} else {
    throw "Neither aapt.exe nor aapt2.exe found in $BtDir"
}

# 7. Compile Java sources strictly against android-10/android-9 android.jar
Write-Host "[2/5] Compiling Java sources..."
$JavaFiles = @(
    Get-ChildItem -Recurse -Filter "*.java" (Join-Path $RootDir "src") | Select-Object -ExpandProperty FullName
    Get-ChildItem -Recurse -Filter "*.java" $GenDir | Select-Object -ExpandProperty FullName
)
& javac -Xlint:-options -encoding UTF-8 -source $JavacSource -target $JavacTarget -bootclasspath $AndroidJar -classpath $AndroidJar -d $ObjDir @JavaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# 8. Convert .class files to Dalvik DEX v035
Write-Host "[3/5] Converting bytecode to Dalvik classes.dex (min-api 9)..."
$ClassFiles = Get-ChildItem -Recurse -Filter "*.class" $ObjDir | Select-Object -ExpandProperty FullName
if (Test-Path $D8) {
    & $D8 --release --min-api 9 --lib $AndroidJar --output $DexDir @ClassFiles
    if ($LASTEXITCODE -ne 0) { throw "d8 failed" }
} elseif (Test-Path $Dx) {
    & $Dx --dex "--output=$(Join-Path $DexDir 'classes.dex')" $ObjDir
    if ($LASTEXITCODE -ne 0) { throw "dx failed" }
} else {
    throw "Neither d8.bat nor dx.bat found in $BtDir"
}

$DexFile = Join-Path $DexDir "classes.dex"
$DexBytes = [System.IO.File]::ReadAllBytes($DexFile)
$DexMagic = [System.Text.Encoding]::ASCII.GetString($DexBytes, 0, 7).Replace("`n", " ")
Write-Host "DEX header: $DexMagic"
if ($DexMagic -ne "dex 035") {
    throw "Expected Dalvik DEX v035 for Android 2.3, got '$DexMagic'"
}

# 9. Package classes.dex into APK
Write-Host "[4/5] Packaging classes.dex into APK..."
Push-Location $DexDir
try {
    if (Test-Path $Aapt) {
        & $Aapt add $UnalignedApk classes.dex | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "aapt add classes.dex failed" }
    } else {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [System.IO.Compression.ZipFile]::Open($UnalignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
        try {
            [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $DexFile, "classes.dex") | Out-Null
        } finally {
            $zip.Dispose()
        }
    }
} finally {
    Pop-Location
}

# 10. Prepare local debug keystore (gitignored) if no release keystore env vars set
$KeystorePath = if ($env:KEYSTORE_PATH) { $env:KEYSTORE_PATH } else { Join-Path $RootDir "keystore\debug.keystore" }
$KeystorePass = if ($env:KEYSTORE_PASS) { $env:KEYSTORE_PASS } else { "android" }
$KeyAlias = if ($env:KEY_ALIAS) { $env:KEY_ALIAS } else { "androiddebugkey" }
$KeyPass = if ($env:KEY_PASS) { $env:KEY_PASS } else { "android" }

if (-not (Test-Path $KeystorePath)) {
    Write-Host "Generating local gitignored Gingerbread-compatible RSA debug keystore at $KeystorePath..."
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $KeystorePath) | Out-Null
    & keytool -genkeypair -v -keystore $KeystorePath -storetype JKS -storepass $KeystorePass -alias $KeyAlias -keypass $KeyPass -keyalg RSA -keysize 2048 -sigalg SHA1withRSA -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

# 11. Align and sign using APK Signature Scheme v1 (JAR signing, SHA1withRSA + SHA-1)
Write-Host "[5/5] Zipaligning and signing APK (Scheme v1 JAR / SHA1withRSA)..."
if (Test-Path $Apksigner) {
    & $Zipalign -f 4 $UnalignedApk $AlignedApk
    if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
    & $Apksigner sign --ks $KeystorePath --ks-key-alias $KeyAlias --ks-pass "pass:$KeystorePass" --key-pass "pass:$KeyPass" --min-sdk-version 9 --v1-signer-name CERT --v1-signing-enabled true --v2-signing-enabled false --v3-signing-enabled false --v4-signing-enabled false --out $OutputApk $AlignedApk
    if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }
    & $Apksigner verify --verbose --min-sdk-version 9 $OutputApk
    if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }
} else {
    & jarsigner -sigalg SHA1withRSA -digestalg SHA1 -keystore $KeystorePath -storepass $KeystorePass -keypass $KeyPass $UnalignedApk $KeyAlias
    if ($LASTEXITCODE -ne 0) { throw "jarsigner failed" }
    & $Zipalign -f 4 $UnalignedApk $OutputApk
    if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
    & jarsigner -verify $OutputApk
    if ($LASTEXITCODE -ne 0) { throw "jarsigner verify failed" }
}

& $Zipalign -c 4 $OutputApk
if ($LASTEXITCODE -ne 0) { throw "zipalign verify failed" }

$size = (Get-Item $OutputApk).Length
Write-Host ""
Write-Host "BUILD SUCCESSFUL!"
Write-Host "Signed APK: $OutputApk ($size bytes)"
Write-Host "Install via USB: adb install -r `"$OutputApk`""
