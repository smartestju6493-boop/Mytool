# 음악 이름 정리 - 휴대폰(또는 PC 폴더)을 읽고, 이름을 바꾸고, 옮기는 로컬 서버
# 이 PC 안에서만 접속할 수 있습니다. 파일을 지우거나 덮어쓰지 않습니다.
$ErrorActionPreference = 'Stop'
$app      = Split-Path -Parent $MyInvocation.MyCommand.Path
$base     = Split-Path -Parent $app
$pathFile = Join-Path $base '폴더.txt'
$logFile  = Join-Path $base '기록.tsv'
$utf8     = New-Object System.Text.UTF8Encoding($true)
$plain    = New-Object System.Text.UTF8Encoding($false)
$audio    = @('.mp3', '.m4a', '.aac', '.flac', '.wav', '.ogg', '.opus', '.wma')
$maxDepth = 3
# Windows PowerShell 5.1 이 배열을 이상한 모양의 JSON으로 바꾸는 문제를 막습니다.
Remove-TypeData System.Array -ErrorAction SilentlyContinue

function Test-Same([string]$a, [string]$b) { return [string]::Equals($a, $b, [StringComparison]::Ordinal) }

function Get-TargetFolder([string]$path) {
    if ($path -match '^[A-Za-z]:\\') {
        $f = $shell.NameSpace($path)
        if (-not $f) { throw "폴더를 찾지 못했습니다: $path" }
        return ,$f
    }
    $parts = @($path.Split('\') | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    if ($parts.Count -gt 0 -and @('내 PC', '내 컴퓨터', 'This PC') -contains $parts[0]) { $parts = @($parts | Select-Object -Skip 1) }
    $folder = $shell.NameSpace(17)
    $first = $true
    foreach ($part in $parts) {
        $next = $null
        foreach ($item in $folder.Items()) { if (Test-Same ([string]$item.Name) $part) { $next = $item; break } }
        if (-not $next) {
            if ($first) { throw "'$part' 이(가) PC에 보이지 않습니다. 휴대폰을 USB로 연결하고 잠금을 푼 뒤, USB 모드를 [파일 전송]으로 바꿔 주세요." }
            throw "'$part' 을(를) 찾지 못했습니다. 휴대폰 잠금이 풀려 있는지, USB 모드가 [파일 전송]인지 확인해 주세요."
        }
        $folder = $next.GetFolder
        $first = $false
    }
    return ,$folder
}

function Read-Items([string]$path) {
    $map = [System.Collections.Generic.Dictionary[string,object]]::new([StringComparer]::Ordinal)
    $folder = Get-TargetFolder $path
    foreach ($item in $folder.Items()) { $map[[string]$item.Name] = $item }
    return ,$map
}

function Has-Name($map, [string]$name, [string]$except) {
    foreach ($k in $map.Keys) {
        if ([string]::Equals($k, $name, [StringComparison]::OrdinalIgnoreCase) -and -not (Test-Same $k $except)) { return $true }
    }
    return $false
}

function Get-Prop($item, [string]$key) { try { return [string]$item.ExtendedProperty($key) } catch { return '' } }

function Read-Paths {
    $p = @([System.IO.File]::ReadAllLines($pathFile, $utf8) | ForEach-Object { $_.Trim().TrimEnd('\') } | Where-Object { $_ -and -not $_.StartsWith('#') })
    if ($p.Count -eq 0) { throw '폴더.txt 가 비어 있습니다.' }
    return ,$p
}

function Read-Log {
    $rows = New-Object System.Collections.Generic.List[object]
    if (Test-Path -LiteralPath $logFile) {
        foreach ($l in ([System.IO.File]::ReadAllLines($logFile, $utf8) | Select-Object -Skip 1)) {
            if ($l) { $c = $l.Split("`t"); $rows.Add(@{ run = [int]$c[0]; time = $c[1]; kind = $c[2]; folder = $c[3]; name = $c[4]; to = $c[5] }) }
        }
    }
    return ,$rows
}

function Write-Log([int]$run, [string]$kind, [string]$folder, [string]$name, [string]$to) {
    if (-not (Test-Path -LiteralPath $logFile)) { [System.IO.File]::WriteAllText($logFile, "회차`t시각`t작업`t폴더`t이름`t새이름또는옮길곳`r`n", $utf8) }
    [System.IO.File]::AppendAllText($logFile, "$run`t$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')`t$kind`t$folder`t$name`t$to`r`n", $utf8)
}

# ---- 화면이 부르는 기능들 ----

function Do-Scan {
    if (-not (Test-Path -LiteralPath $pathFile)) { return @{ setup = $true } }
    $paths = Read-Paths
    $songs = New-Object System.Collections.Generic.List[object]
    $seen  = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $stack = New-Object System.Collections.Generic.Stack[object]
    for ($i = $paths.Count - 1; $i -ge 0; $i--) { $stack.Push(@{ path = $paths[$i]; folder = $null; depth = 0 }) }
    while ($stack.Count -gt 0) {
        $cur = $stack.Pop()
        if (-not $seen.Add($cur.path)) { continue }
        Write-Host "  읽는 중: $($cur.path)"
        $folder = $cur.folder
        if ($null -eq $folder) { $folder = Get-TargetFolder $cur.path }
        foreach ($item in $folder.Items()) {
            $name = [string]$item.Name
            if ($item.IsFolder -and $name -notmatch '\.(zip|cab|7z|rar)$') {
                if ($cur.depth -lt $maxDepth) { $stack.Push(@{ path = "$($cur.path)\$name"; folder = $item.GetFolder; depth = $cur.depth + 1 }) }
                continue
            }
            if ($name -notmatch '(\.[A-Za-z0-9]{1,5})$' -or $audio -notcontains $Matches[1].ToLowerInvariant()) { continue }
            $sec = 0; $d = Get-Prop $item 'System.Media.Duration'
            if ($d -match '^\d+$') { $sec = [math]::Round([double]$d / 10000000) }
            $songs.Add(@{ folder = $cur.path; name = $name; sec = $sec })
        }
    }
    Write-Host "  음악 $($songs.Count)곡"
    return @{ dest = $paths[0]; folders = [string[]]$paths; songs = $songs.ToArray(); log = (Read-Log).ToArray() }
}

# 화면에서 정한 폴더를 저장합니다. 실제로 열리는 폴더만 받습니다.
function Do-SaveFolders($q) {
    $paths = @($q.paths | ForEach-Object { ([string]$_).Trim().Trim('"').TrimEnd('\') } | Where-Object { $_ })
    if ($paths.Count -eq 0) { throw '모으는 곳을 적어 주세요.' }
    foreach ($p in $paths) { [void](Get-TargetFolder $p) }
    [System.IO.File]::WriteAllLines($pathFile, [string[]]$paths, $utf8)
    return @{ ok = $true }
}

function Do-Rename($q) {
    $map = Read-Items $q.folder
    if (-not $map.ContainsKey($q.name)) {
        if ($q.undo) { return @{ skipped = $true } }
        throw '파일을 찾지 못했습니다. 다시 읽기를 눌러 주세요.'
    }
    if (Has-Name $map $q.to $q.name) { throw '같은 이름의 파일이 이미 있습니다.' }
    if (-not $q.undo) { Write-Log $q.run '이름' $q.folder $q.name $q.to }
    $map[$q.name].Name = $q.to
    foreach ($w in 0, 300, 700, 1500, 3000) {
        Start-Sleep -Milliseconds $w
        if ((Read-Items $q.folder).ContainsKey($q.to)) { return @{ ok = $true } }
    }
    throw '이름이 바뀌지 않았습니다.'
}

function Do-Move($q) {
    $map = Read-Items $q.folder
    if (-not $map.ContainsKey($q.name)) {
        if ($q.undo) { return @{ skipped = $true } }
        throw '파일을 찾지 못했습니다. 다시 읽기를 눌러 주세요.'
    }
    if (Has-Name (Read-Items $q.to) $q.name '') { throw '옮길 곳에 같은 이름의 파일이 이미 있습니다.' }
    $size = Get-Prop $map[$q.name] 'System.Size'
    if (-not $q.undo) { Write-Log $q.run '이동' $q.folder $q.name $q.to }
    (Get-TargetFolder $q.to).MoveHere($map[$q.name], 4)
    $until = (Get-Date).AddSeconds(120)
    $there = $false
    do {
        Start-Sleep -Milliseconds 300
        $dst = Read-Items $q.to
        $there = $dst.ContainsKey($q.name) -and (Test-Same (Get-Prop $dst[$q.name] 'System.Size') $size)
    } while (-not $there -and (Get-Date) -lt $until)
    if (-not $there) { throw '새 폴더에 나타나지 않았습니다.' }
    foreach ($w in 0, 500, 1500, 3000, 5000) {
        Start-Sleep -Milliseconds $w
        if (-not (Read-Items $q.folder).ContainsKey($q.name)) { return @{ ok = $true } }
    }
    throw '복사는 됐는데 원래 파일이 남아 있습니다.'
}

function Do-Lookup($q) {
    # 곡 제목으로 애플의 공개 음악 검색을 씁니다. 보내는 것은 제목(과 가수)뿐입니다.
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
    $term = [Uri]::EscapeDataString("$($q.title) $($q.artist)".Trim())
    $r = Invoke-RestMethod -Uri "https://itunes.apple.com/search?term=$term&entity=song&country=US&limit=25" -TimeoutSec 12
    $list = New-Object System.Collections.Generic.List[object]
    foreach ($x in @($r.results)) {
        if ($x.trackName) { $list.Add(@{ title = [string]$x.trackName; artist = [string]$x.artistName; sec = [math]::Round([double]$x.trackTimeMillis / 1000) }) }
    }
    return @{ results = $list.ToArray() }
}

function Do-Api([string]$name, $q) {
    switch ($name) {
        'scan'     { return Do-Scan }
        'rename'   { return Do-Rename $q }
        'move'     { return Do-Move $q }
        'lookup'   { return Do-Lookup $q }
        'folders'  { return Do-SaveFolders $q }
        'log'      { return @{ log = (Read-Log).ToArray() } }
        'undone'   { Write-Log $q.run '되돌림' '' '' ''; return @{ ok = $true } }
        'quit'     { $script:running = $false; return @{ ok = $true } }
    }
    throw '알 수 없는 요청입니다.'
}

# ---- 서버 ----

function Send($ctx, [int]$code, [string]$type, [byte[]]$bytes) {
    $ctx.Response.StatusCode = $code
    $ctx.Response.ContentType = $type
    $ctx.Response.Headers['Cache-Control'] = 'no-store'
    $ctx.Response.ContentLength64 = $bytes.Length
    $ctx.Response.OutputStream.Write($bytes, 0, $bytes.Length)
    $ctx.Response.Close()
}

$shell = New-Object -ComObject Shell.Application
$token = [Guid]::NewGuid().ToString('N')
$listener = $null
foreach ($port in 8766..8775) {
    $listener = New-Object System.Net.HttpListener
    $listener.Prefixes.Add("http://localhost:$port/")
    try { $listener.Start(); break } catch { $listener = $null }
}
if (-not $listener) { Write-Host '  프로그램을 시작하지 못했습니다. 이미 켜진 창이 있으면 닫고 다시 실행해 주세요.' -ForegroundColor Red; exit 1 }

$url = "http://localhost:$port/?t=$token"
Write-Host ''
Write-Host '  음악 이름 정리가 켜졌습니다.' -ForegroundColor Green
Write-Host "  브라우저가 안 열리면 이 주소로 들어가세요: $url"
Write-Host '  다 쓰면 이 창을 닫으세요.'
Write-Host ''
Start-Process $url

$script:running = $true
try {
    while ($script:running) {
        $task = $listener.GetContextAsync()
        while (-not $task.Wait(500)) { }
        $ctx = $task.Result
        try {
            $path = $ctx.Request.Url.AbsolutePath
            if ($ctx.Request.HttpMethod -eq 'GET' -and $path -eq '/') {
                if ($ctx.Request.QueryString['t'] -ne $token) { Send $ctx 403 'text/plain; charset=utf-8' $plain.GetBytes('프로그램을 다시 실행해 주세요.'); continue }
                Send $ctx 200 'text/html; charset=utf-8' ([System.IO.File]::ReadAllBytes((Join-Path $app 'index.html')))
            } elseif ($ctx.Request.HttpMethod -eq 'GET' -and $path -eq '/names.js') {
                Send $ctx 200 'text/javascript; charset=utf-8' ([System.IO.File]::ReadAllBytes((Join-Path $app 'names.js')))
            } elseif ($ctx.Request.HttpMethod -eq 'POST' -and $path.StartsWith('/api/')) {
                if ($ctx.Request.Headers['X-Token'] -ne $token) { Send $ctx 403 'application/json; charset=utf-8' $plain.GetBytes('{"error":"token"}'); continue }
                $reader = New-Object System.IO.StreamReader($ctx.Request.InputStream, $plain)
                $body = $reader.ReadToEnd()
                $q = $null
                if ($body) { $q = $body | ConvertFrom-Json }
                $code = 200
                try { $out = Do-Api $path.Substring(5) $q }
                catch { $code = 500; $out = @{ error = $_.Exception.Message }; Write-Host "  ! $($_.Exception.Message)" -ForegroundColor Yellow }
                Send $ctx $code 'application/json; charset=utf-8' $plain.GetBytes((ConvertTo-Json -InputObject $out -Depth 6 -Compress))
            } else { Send $ctx 404 'text/plain' $plain.GetBytes('not found') }
        } catch { try { $ctx.Response.Abort() } catch {} }
    }
} finally { $listener.Stop(); $listener.Close() }
