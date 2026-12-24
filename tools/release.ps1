$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
[Console]::InputEncoding = [System.Text.Encoding]::UTF8
try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
} catch { }

$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$gradleFile = Join-Path $root "app\build.gradle.kts"
$repo = "ScarFace11/khl-matches"
$headers = $null

function Show-HttpError([string]$what, $err) {
    $msg = $err.Exception.Message
    try {
        $resp = $err.Exception.Response
        if ($resp -ne $null) {
            $reader = New-Object System.IO.StreamReader($resp.GetResponseStream())
            $body = $reader.ReadToEnd()
            $reader.Dispose()
            if (-not [string]::IsNullOrWhiteSpace($body)) { $msg = $body }
        }
    } catch { }
    Write-Host ""
    Write-Host "Ошибка $what : $msg"
}

function Send-Json([string]$method, [string]$uri, $obj) {
    $json = $obj | ConvertTo-Json
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    return Invoke-RestMethod -Method $method -Uri $uri -Headers $headers -ContentType "application/json; charset=utf-8" -Body $bytes
}

function Remove-Release([long]$releaseId, [string]$tag) {
    try {
        Invoke-RestMethod -Method Delete -Uri "https://api.github.com/repos/$repo/releases/$releaseId" -Headers $headers | Out-Null
    } catch {
        Show-HttpError "при удалении релиза $tag" $_
        return $false
    }
    # Удаляем и тег, иначе он остаётся висеть в репозитории.
    try {
        Invoke-RestMethod -Method Delete -Uri "https://api.github.com/repos/$repo/git/refs/tags/$tag" -Headers $headers | Out-Null
    } catch {
        Write-Host "Тег $tag не удалён (возможно, его уже нет)."
    }
    return $true
}

# ---------- Версия ----------

$text = [IO.File]::ReadAllText($gradleFile, [Text.Encoding]::UTF8)
$codeMatch = [regex]::Match($text, 'versionCode\s*=\s*(\d+)')
$nameMatch = [regex]::Match($text, 'versionName\s*=\s*"([^"]+)"')
if (-not $codeMatch.Success -or -not $nameMatch.Success) {
    Write-Host "Не удалось прочитать версию из app/build.gradle.kts"
    exit 1
}
$oldCode = [int]$codeMatch.Groups[1].Value
$oldName = $nameMatch.Groups[1].Value

Write-Host ""
Write-Host "Текущая версия: $oldName (versionCode $oldCode)"
Write-Host ""

$newName = (Read-Host "Введите новую версию (например 1.6)").Trim()
if ($newName -notmatch '^\d+(\.\d+)*$') {
    Write-Host "Неверный формат. Нужно, например: 1.6"
    exit 1
}
$sameVersion = ($newName -eq $oldName)
if ($sameVersion) {
    $newCode = $oldCode
    Write-Host "Версия $newName уже текущая. Будет повторная выкладка релиза v$newName."
} else {
    $newCode = $oldCode + 1
}
$tag = "v$newName"

# ---------- Доступ к GitHub ----------

$cred = ("protocol=https`nhost=github.com`n`n" | git credential fill) -join "`n"
$token = ""
foreach ($l in ($cred -split "`n")) {
    if ($l -like "password=*") { $token = $l.Trim().Substring(9).Trim() }
}
if (-not $token) {
    Write-Host "Не найден вход в GitHub (git credential)."
    exit 1
}
$headers = @{
    Authorization = "Bearer $token"
    "User-Agent"  = "khl-release-script"
    Accept        = "application/vnd.github+json"
}

$existing = $null
try {
    $existing = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases/tags/$tag" -Headers $headers
} catch {
    $existing = $null
}

# ---------- Список изменений ----------

Write-Host ""
if ($existing) {
    Write-Host "Релиз $tag уже есть на GitHub."
    $again = Read-Host "Пересоздать его? (y/n)"
    if ($again -notmatch '^[yYдД]') {
        Write-Host "Отменено."
        exit 0
    }
    Write-Host "Что нового в версии $newName ? (пустая строка — оставить старый список изменений)"
} else {
    Write-Host "Что нового в версии $newName ?"
}
Write-Host "Пишите по одной строке. Пустая строка — закончить."
$lines = @()
while ($true) {
    $line = Read-Host "-"
    if ([string]::IsNullOrWhiteSpace($line)) { break }
    $lines += ("- " + $line.Trim())
}
$body = ($lines -join "`n")
if ([string]::IsNullOrWhiteSpace($body)) {
    if ($existing -and -not [string]::IsNullOrWhiteSpace($existing.body)) {
        $body = $existing.body
    } else {
        Write-Host "Список изменений пустой."
        exit 1
    }
}

Write-Host ""
Write-Host "Версия: $newName (versionCode $newCode)"
Write-Host "Изменения:"
Write-Host $body
Write-Host ""
$confirm = Read-Host "Собрать и выложить релиз? (y/n)"
if ($confirm -notmatch '^[yYдД]') {
    Write-Host "Отменено."
    exit 0
}

# ---------- Изменение версии и сборка ----------

if (-not $sameVersion) {
    $text = [regex]::Replace($text, 'versionCode\s*=\s*\d+', "versionCode = $newCode")
    $text = [regex]::Replace($text, 'versionName\s*=\s*"[^"]+"', "versionName = `"$newName`"")
    [IO.File]::WriteAllText($gradleFile, $text, (New-Object System.Text.UTF8Encoding($false)))
}

Write-Host ""
Write-Host "Сборка APK..."
& (Join-Path $root "gradlew.bat") assembleRelease --console=plain
if ($LASTEXITCODE -ne 0) {
    Write-Host "Ошибка сборки. APK не создан."
    exit 1
}
$apk = Join-Path $root "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $apk)) {
    Write-Host "APK не найден."
    exit 1
}
Copy-Item $apk (Join-Path $root "Матчи-КХЛ.apk") -Force

# ---------- Код на GitHub ----------

Write-Host ""
Write-Host "Отправка кода на GitHub..."
git add -A
git diff --cached --quiet
if ($LASTEXITCODE -ne 0) {
    git commit -m "Release $tag" | Out-Null
    if ($LASTEXITCODE -ne 0) {
        Write-Host "Не удалось сделать коммит."
        exit 1
    }
} else {
    Write-Host "Новых изменений для коммита нет."
}
git push origin main
if ($LASTEXITCODE -ne 0) {
    Write-Host "Не удалось отправить код на GitHub."
    exit 1
}

# ---------- Релиз на GitHub ----------

$prev = $null
try {
    $releases = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases?per_page=30" -Headers $headers
    if ($releases) {
        $prev = $releases | Where-Object { $_.tag_name -ne $tag } | Select-Object -First 1
    }
} catch {
    Show-HttpError "при чтении списка релизов" $_
}

if ($existing) {
    Write-Host ""
    Write-Host "Удаляем старый релиз $tag..."
    if (-not (Remove-Release $existing.id $tag)) {
        Write-Host "Не удалось удалить старый релиз. Выкладка остановлена."
        exit 1
    }
}

Write-Host ""
Write-Host "Создаём релиз $tag..."
$created = $null
try {
    # Сначала черновик: если загрузка APK не удастся, пользователи не увидят релиз без файла.
    $created = Send-Json "Post" "https://api.github.com/repos/$repo/releases" @{
        tag_name         = $tag
        target_commitish = "main"
        name             = "Матчи КХЛ $newName"
        body             = $body
        draft            = $true
        prerelease       = $false
    }
    $uploadUrl = "https://uploads.github.com/repos/$repo/releases/$($created.id)/assets?name=Matches-KHL.apk"
    Invoke-RestMethod -Method Post -Uri $uploadUrl -Headers $headers -ContentType "application/vnd.android.package-archive" -InFile $apk | Out-Null
    # Публикуем только после успешной загрузки APK.
    $published = Send-Json "Patch" "https://api.github.com/repos/$repo/releases/$($created.id)" @{ draft = $false }
    Write-Host "Релиз создан: $($published.html_url)"
    Write-Host "APK загружен: Matches-KHL.apk"
} catch {
    Show-HttpError "при создании релиза" $_
    if ($created) {
        Write-Host "Удаляем незавершённый релиз..."
        Remove-Release $created.id $tag | Out-Null
    }
    Write-Host "Релиз не выложен. Исправьте ошибку и запустите скрипт снова с той же версией $newName."
    exit 1
}

if ($prev) {
    Write-Host ""
    $del = Read-Host "Удалить предыдущий релиз $($prev.tag_name)? (y/n)"
    if ($del -match '^[yYдД]') {
        if (Remove-Release $prev.id $prev.tag_name) {
            Write-Host "Старый релиз $($prev.tag_name) и его тег удалены."
        }
    }
}

Write-Host ""
Write-Host "Готово. Версия $newName выложена на GitHub."
