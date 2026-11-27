# Builds a signed release APK without Gradle, using only Android SDK build-tools + Android Studio's JDK.
# Output: android\build\ChargeGuard-release.apk
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$bt = "$sdk\build-tools\36.0.0"
$androidJar = "$sdk\platforms\android-34\android.jar"
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$secrets = Join-Path $root 'secrets'
$out = Join-Path $here 'build'

function Invoke-Step($name, [scriptblock]$cmd) {
    Write-Host "== $name"
    & $cmd
    if ($LASTEXITCODE -ne 0) { throw "$name failed (exit $LASTEXITCODE)" }
}

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force "$out\gen", "$out\classes", "$out\dex" | Out-Null

# --- release keystore (created once, kept in secrets\) ---
$ks = Join-Path $secrets 'release.jks'
$pwFile = Join-Path $secrets 'keystore.pass'
if (-not (Test-Path $ks)) {
    New-Item -ItemType Directory -Force $secrets | Out-Null
    $bytes = New-Object byte[] 24
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $pw = [Convert]::ToBase64String($bytes) -replace '[+/=]', 'x'
    [IO.File]::WriteAllText($pwFile, $pw)
    Invoke-Step 'keytool' { keytool -genkeypair -keystore $ks -alias chargeguard -keyalg RSA -keysize 2048 -validity 10000 -storepass:file $pwFile -keypass:file $pwFile -dname 'CN=ChargeGuard' }
}

Invoke-Step 'aapt2 compile' { & "$bt\aapt2.exe" compile --dir "$here\res" -o "$out\res.zip" }
Invoke-Step 'aapt2 link' { & "$bt\aapt2.exe" link -o "$out\base.apk" -I $androidJar --manifest "$here\AndroidManifest.xml" --java "$out\gen" --min-sdk-version 26 --target-sdk-version 28 --version-code 2 --version-name 1.1 "$out\res.zip" }

$sources = @(Get-ChildItem -Recurse "$here\src", "$out\gen" -Filter *.java | ForEach-Object FullName)
Invoke-Step 'javac' { javac --release 11 -encoding UTF-8 -nowarn -cp $androidJar -d "$out\classes" @sources }
Invoke-Step 'jar' { jar cf "$out\classes.jar" -C "$out\classes" . }
Invoke-Step 'd8' { & "$bt\d8.bat" --release --min-api 26 --lib $androidJar --output "$out\dex" "$out\classes.jar" }

Invoke-Step 'add dex' { py -I -c "import zipfile,sys; z=zipfile.ZipFile(sys.argv[1],'a',zipfile.ZIP_DEFLATED); z.write(sys.argv[2],'classes.dex'); z.close()" "$out\base.apk" "$out\dex\classes.dex" }
Invoke-Step 'zipalign' { & "$bt\zipalign.exe" -p -f 4 "$out\base.apk" "$out\aligned.apk" }
Invoke-Step 'apksigner' { & "$bt\apksigner.bat" sign --ks $ks --ks-key-alias chargeguard --ks-pass "file:$pwFile" --out "$out\ChargeGuard-release.apk" "$out\aligned.apk" }
Invoke-Step 'verify' { & "$bt\apksigner.bat" verify "$out\ChargeGuard-release.apk" }
Write-Host "OK: $out\ChargeGuard-release.apk"
