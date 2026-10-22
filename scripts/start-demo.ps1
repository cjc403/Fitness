<#
  演示模式（组会 / 客户演示专用）

  和日常启动的区别只有两点：
    1. 用独立的 H2 数据库文件 data/fitness-demo，不碰本地开发库，也不碰生产库；
    2. 启用 demo profile，启动时自动生成 320 名演示会员 + 课程 + 排课 + 体测，
       足够把「会员画像」「营销活动」的分布和筛选演示清楚。

  演示数据按门店编码 DEMO-VENUE 判断，重复启动不会重复插入。
#>
param([switch]$NoBrowser)

$ErrorActionPreference = 'Stop'

# 预期之内的反对意见（端口被占、缺制品）用这个清晰地告知并退出，
# 不要用 throw：双击启动时一堆红色堆栈只会让人以为程序坏了。
function Stop-WithMessage([string]$Title, [string]$Detail) {
    Write-Host ''
    Write-Host $Title -ForegroundColor Yellow
    if ($Detail) { Write-Host $Detail -ForegroundColor DarkGray }
    Write-Host ''
    exit 1
}

$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$backendRoot = Join-Path $projectRoot 'fitness-backend'
$jar = Join-Path $backendRoot 'target\fitness-backend-1.0.0.jar'
$java = Join-Path $projectRoot '.tools\jdk-17\bin\java.exe'

if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) {
    Stop-WithMessage "缺少后端制品：$jar" "先双击 start.bat 正常启动一次，构建出制品后再用演示模式。"
}
if (-not (Test-Path -LiteralPath $java -PathType Leaf)) {
    $java = (Get-Command java -ErrorAction Stop).Source
}

# 先看清楚占着端口的是谁，再决定是“已经在跑”还是“需要用户处理”。
# 只报一句“端口被占”是不负责任的：尤其当占用者就是上一次的演示实例时，
# 用户根本找不到所谓“那个窗口”。
$busy = Get-NetTCPConnection -LocalPort 8080, 9091 -State Listen -ErrorAction SilentlyContinue
if ($busy) {
    $owners = @($busy | Select-Object -ExpandProperty OwningProcess -Unique)
    $detail = @(foreach ($procId in $owners) {
        $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$procId" -ErrorAction SilentlyContinue
        if ($proc) {
            [pscustomobject]@{
                Id      = $procId
                Name    = $proc.Name
                Command = [string]$proc.CommandLine
            }
        }
    })

    # 占用者全是演示实例：重复双击不该报错，直接把页面打开。
    $demoOwners = @($detail | Where-Object { $_.Command -match 'fitness-backend-1\.0\.0\.jar' -and $_.Command -match 'profiles\.active=demo' })
    if ($detail.Count -gt 0 -and $demoOwners.Count -eq $detail.Count) {
        $ids = ($demoOwners | ForEach-Object { $_.Id }) -join ', '
        Write-Host ''
        Write-Host "演示模式已经在运行（PID $ids），不需要重复启动。" -ForegroundColor Green
        $alreadyFrontend = $null -ne (Get-NetTCPConnection -LocalPort 5173 -State Listen -ErrorAction SilentlyContinue)
        if ($alreadyFrontend) {
            Write-Host ' 正在打开 http://localhost:5173/login' -ForegroundColor DarkGray
            Start-Process 'http://localhost:5173/login'
        } else {
            Write-Host ' 前端还没起：另开一个窗口双击 start.bat（它只会启动前端）。' -ForegroundColor Yellow
        }
        Write-Host ''
        exit 0
    }

    $names = ($detail | ForEach-Object { "PID $($_.Id) ($($_.Name))" }) -join ', '
    $dailyOwner = @($detail | Where-Object { $_.Command -match 'fitness-backend-1\.0\.0\.jar' })
    if ($dailyOwner.Count -gt 0) {
        Stop-WithMessage "日常后端正在运行（$names），占用了 8080/9091。" '先关掉运行日常后端的那个窗口（或在其中按 Ctrl+C），再启动演示模式。'
    }
    Stop-WithMessage "端口 8080/9091 被其它程序占用（$names）。" '先结束该程序，再启动演示模式。'
}

Write-Host ''
Write-Host '========================================' -ForegroundColor DarkCyan
Write-Host ' FitChain 演示模式（独立数据库）' -ForegroundColor Cyan
Write-Host '========================================' -ForegroundColor DarkCyan
Write-Host ' 数据库：fitness-backend/data/fitness-demo（与本地开发库无关）' -ForegroundColor DarkGray
Write-Host ' 演示数据：320 名会员 · 课程 · 排课 · 体测，首次启动约 2 秒生成' -ForegroundColor DarkGray
Write-Host ' 前端：另开一个终端双击 start.bat（它会检测到后端已就绪，只启动前端）' -ForegroundColor DarkGray
Write-Host ' 关闭本窗口即结束演示模式' -ForegroundColor DarkGray
Write-Host ''

$demoDb = 'jdbc:h2:file:./data/fitness-demo;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=ROLE'

# 前端没起的时候不要去开一个死链接，直接告诉人怎么把它开起来。
$frontendUp = $null -ne (Get-NetTCPConnection -LocalPort 5173 -State Listen -ErrorAction SilentlyContinue)
if (-not $frontendUp) {
    Write-Host ' 前端尚未启动：另开一个窗口双击 start.bat（它会发现后端已就绪，只启动前端）' -ForegroundColor Yellow
    Write-Host ''
} elseif (-not $NoBrowser) {
    Start-Process 'http://localhost:5173/login'
}

Set-Location $backendRoot
& $java '-jar' $jar '--spring.profiles.active=demo' '--management.server.port=9091' "--spring.datasource.url=$demoDb"
