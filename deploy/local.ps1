param([ValidateSet('start','status','pair-code','inspect','cart','draft','metrics','revoke','peek')][string]$Action='status')
$ErrorActionPreference='Stop'
$root = Split-Path $PSScriptRoot -Parent
$env:MUSE_HAND_STATE = Join-Path $root '.build/windows-state'
$env:MUSE_HAND_LAB = '1'
$env:PYTHONUTF8 = '1'
$env:PYTHONIOENCODING = 'utf-8'
$OutputEncoding = [Text.UTF8Encoding]::new($false)
$cli = Join-Path $root 'muse-skill/phone.py'
switch($Action) {
    'start' {
        python -m pip show aiohttp *> $null
        if ($LASTEXITCODE) { throw "Run python -m pip install -r relay-server/requirements.txt" }
        python (Join-Path $root 'relay-server/relay.py')
    }
    'peek' {
        '{"kind":"peek","app":"com.shixiseng.activity"}' | python $cli submit --wait 185
    }
    {$_ -in @('inspect','cart','draft')} {
        $task = @{app='dev.muse.practice';kind=$Action}
        if ($Action -eq 'cart') { $task.product = '牛奶'; $task.max_fen = 1200 }
        if ($Action -eq 'draft') { $task.field = '正文'; $task.text = '来自 Muse 的测试草稿' }
        ($task | ConvertTo-Json -Compress) | python $cli submit --wait 185
    }
    default { python $cli $Action }
}
exit $LASTEXITCODE
