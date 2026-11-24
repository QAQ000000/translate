#Requires -Version 7.0
param(
    [string]$SourceDir = "",
    [string]$BuildDir = "",
    [string]$NdkDir = "C:/Android/ndk/28.2.13676358",
    [string]$Cmake = "C:/Android/cmake/3.22.1/bin/cmake.exe",
    [int]$Jobs = 4,
    [switch]$PrepareSources,
    [switch]$Install
)

$ErrorActionPreference = "Stop"
$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot "../.."))
if (!$SourceDir) { $SourceDir = Join-Path $repoRoot "work/bergamot-native/source" }
if (!$BuildDir) { $BuildDir = Join-Path $repoRoot "work/bergamot-native/build-arm64" }
$SourceDir = [IO.Path]::GetFullPath($SourceDir)
$BuildDir = [IO.Path]::GetFullPath($BuildDir)

function Invoke-Git([string[]]$GitArgs) {
    & git @GitArgs
    if ($LASTEXITCODE -ne 0) { throw "git failed: $($GitArgs -join ' ')" }
}

function Apply-Patch([string]$Directory, [string]$Patch) {
    & git -C $Directory apply --reverse --check $Patch 2>$null
    if ($LASTEXITCODE -eq 0) { return }
    Invoke-Git -GitArgs @("-C", $Directory, "apply", "--check", $Patch)
    Invoke-Git -GitArgs @("-C", $Directory, "apply", $Patch)
}

if ($PrepareSources) {
    $sources = Get-Content -LiteralPath (Join-Path $PSScriptRoot "sources.json") -Raw |
        ConvertFrom-Json
    foreach ($source in $sources) {
        $checkout = [IO.Path]::GetFullPath((Join-Path $SourceDir $source.path))
        if (!(Test-Path -LiteralPath (Join-Path $checkout ".git"))) {
            if ((Test-Path -LiteralPath $checkout) -and
                    (Get-ChildItem -LiteralPath $checkout -Force | Select-Object -First 1)) {
                throw "Refusing to replace nonempty source directory: $checkout"
            }
            Invoke-Git -GitArgs @("-c", "core.longpaths=true", "init", "--quiet", $checkout)
            Invoke-Git -GitArgs @("-C", $checkout, "remote", "add", "origin", $source.repository)
            Invoke-Git -GitArgs @("-C", $checkout, "-c", "core.longpaths=true", "fetch",
                         "--depth=1", "origin", $source.commit)
            Invoke-Git -GitArgs @("-C", $checkout, "-c", "core.longpaths=true", "checkout",
                         "--quiet", "--detach", "FETCH_HEAD")
        }
        $revision = & git -C $checkout rev-parse HEAD
        if ($LASTEXITCODE -ne 0 -or $revision -ne $source.commit) {
            throw "Unexpected revision at $checkout; expected $($source.commit)"
        }
    }

    # ssplit's internal PCRE build consumes this exact release. Avoid relying on
    # the external project's unverified download or a previous machine's cache.
    $pcreDir = Join-Path $SourceDir "3rd_party/ssplit-cpp/src/3rd-party/pcre2-10.39"
    if (!(Test-Path -LiteralPath (Join-Path $pcreDir "configure"))) {
        $downloadDir = Join-Path $SourceDir "../downloads"
        New-Item -ItemType Directory -Force -Path $downloadDir | Out-Null
        $archive = Join-Path $downloadDir "pcre2-10.39.tar.gz"
        if (!(Test-Path -LiteralPath $archive)) {
            Invoke-WebRequest -Uri "https://github.com/PhilipHazel/pcre2/releases/download/pcre2-10.39/pcre2-10.39.tar.gz" -OutFile $archive
        }
        $expected = "0781bd2536ef5279b1943471fdcdbd9961a2845e1d2c9ad849b9bd98ba1a9bd4"
        if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) {
            throw "PCRE2 archive SHA-256 mismatch: $archive"
        }
        New-Item -ItemType Directory -Force -Path $pcreDir | Out-Null
        & tar -xf $archive -C $pcreDir --strip-components=1
        if ($LASTEXITCODE -ne 0) { throw "PCRE2 extraction failed" }
    }
}

if (!(Test-Path -LiteralPath (Join-Path $SourceDir "src/translator/service.cpp"))) {
    throw "Bergamot sources missing; use -PrepareSources or supply -SourceDir"
}
Apply-Patch $SourceDir (Join-Path $PSScriptRoot "shutdown-enqueue.patch")
Apply-Patch (Join-Path $SourceDir "3rd_party/marian-dev") `
    (Join-Path $PSScriptRoot "marian-no-submodule-update.patch")
Apply-Patch (Join-Path $SourceDir "3rd_party/ssplit-cpp") `
    (Join-Path $PSScriptRoot "ssplit-ninja.patch")

$cmakeDir = Split-Path -Parent $Cmake
$configureArgs = @(
    "-S", $SourceDir, "-B", $BuildDir, "-G", "Ninja",
    "-DCMAKE_MAKE_PROGRAM=$cmakeDir/ninja.exe",
    "-DCMAKE_TOOLCHAIN_FILE=$NdkDir/build/cmake/android.toolchain.cmake",
    "-DCMAKE_PROJECT_bergamot_translator_INCLUDE=$PSScriptRoot/jni-target.cmake",
    "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-29", "-DANDROID_STL=c++_static",
    "-DCMAKE_BUILD_TYPE=Release", "-DBUILD_ARCH=armv8-a", "-DBUILD_SHARED_LIBS=OFF",
    "-DCOMPILE_CPU=ON", "-DCOMPILE_CUDA=OFF", "-DCOMPILE_EXAMPLES=OFF",
    "-DCOMPILE_LIBRARY_ONLY=ON", "-DCOMPILE_PYTHON=OFF", "-DCOMPILE_SERVER=OFF",
    "-DCOMPILE_TESTS=OFF", "-DCOMPILE_WASM=OFF", "-DGIT_SUBMODULE=OFF",
    "-DUSE_APPLE_ACCELERATE=OFF", "-DUSE_CCACHE=OFF", "-DUSE_CUDNN=OFF",
    "-DUSE_DOXYGEN=OFF", "-DUSE_FBGEMM=OFF", "-DUSE_INTGEMM=OFF", "-DUSE_MKL=OFF",
    "-DUSE_MPI=OFF", "-DUSE_NCCL=OFF", "-DUSE_RUY=ON", "-DUSE_RUY_SGEMM=ON",
    "-DUSE_SENTENCEPIECE=ON", "-DUSE_SIMD_UTILS=OFF", "-DUSE_STATIC_LIBS=ON",
    "-DUSE_WASM_COMPATIBLE_SOURCE=OFF", "-DRUY_MINIMAL_BUILD=ON",
    "-DSSPLIT_COMPILE_LIBRARY_ONLY=ON", "-DSSPLIT_USE_INTERNAL_PCRE2=ON"
)
& $Cmake @configureArgs
if ($LASTEXITCODE -ne 0) { throw "Bergamot configure failed" }

# A successful build must consume the versioned JNI, never the old ignored PoC.
$commands = Get-Content -LiteralPath (Join-Path $BuildDir "compile_commands.json") -Raw |
    ConvertFrom-Json
$jni = @($commands | Where-Object { $_.file -match '[/\\]bergamot_jni\.cpp$' })
$expectedJni = [IO.Path]::GetFullPath((Join-Path $repoRoot "app/src/main/cpp/bergamot_jni.cpp"))
if ($jni.Count -ne 1 -or [IO.Path]::GetFullPath($jni[0].file) -ne $expectedJni) {
    throw "Build does not consume the repository Bergamot JNI source"
}
& $Cmake --build $BuildDir --target lingualive_bergamot --parallel $Jobs
if ($LASTEXITCODE -ne 0) { throw "Bergamot native build failed" }

# Existing PoC defines the target in app/; clean upstream gets it at root.
$library = Join-Path $BuildDir "liblingualive_bergamot.so"
if (!(Test-Path -LiteralPath $library)) {
    $library = Join-Path $BuildDir "app/liblingualive_bergamot.so"
}
if (!(Test-Path -LiteralPath $library)) { throw "Bergamot library missing" }
if ($Install) {
    $destination = Join-Path $repoRoot "app/src/main/jniLibs/arm64-v8a/liblingualive_bergamot.so"
    Copy-Item -LiteralPath $library -Destination $destination
    $library = $destination
}
Get-FileHash -LiteralPath $library -Algorithm SHA256 |
    ForEach-Object { Write-Output "$($_.Hash.ToLowerInvariant())  $($_.Path)" }
