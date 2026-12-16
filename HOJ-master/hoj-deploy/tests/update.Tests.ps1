$ErrorActionPreference = 'Stop'
$deploy = Split-Path -Parent $PSScriptRoot
$testRoot = Join-Path ([IO.Path]::GetTempPath()) ('hoj-update-test-' + [guid]::NewGuid().ToString('N'))
$app = Join-Path $testRoot 'app'
$entry = Join-Path $app 'hoj-deploy/update.ps1'
New-Item -ItemType Directory -Path (Split-Path -Parent $entry) -Force | Out-Null
foreach ($scriptName in 'update.ps1','update-backups.ps1','local-compose.ps1') {
    Copy-Item -LiteralPath (Join-Path $deploy $scriptName) -Destination (Split-Path -Parent $entry)
}
foreach ($file in @('compose.yaml','compose.dev.yaml','compose.rag.yaml','compose.video.yaml','compose.rag-rerank.yaml','compose.rag-context.yaml','compose.learning-replay.yaml','.env.rag.local')) {
    Set-Content -LiteralPath (Join-Path $app $file) -Value '# fixture only'
}

function Assert-Test($Condition, [string]$Message) { if (!$Condition) { throw $Message } }
function Get-FixtureImage([string]$Key) {
    $hash = [Security.Cryptography.SHA256]::Create()
    try {
        $bytes = $hash.ComputeHash([Text.Encoding]::UTF8.GetBytes($Key))
        return 'sha256:' + [BitConverter]::ToString($bytes).Replace('-','').ToLowerInvariant()
    } finally { $hash.Dispose() }
}
function global:Invoke-RestMethod {
    Assert-Test ($args -contains 'http://127.0.0.1:6688/api/get-website-config') 'unexpected HTTP request'
    return @{status=200}
}
function global:Start-Sleep { }
function global:docker {
    $a = @($args)
    $global:LASTEXITCODE = 0
    [void]$global:Fixture.calls.Add($a)
    $f = $global:Fixture
    if ($a[0] -eq 'info') { return '29.0.1' }
    if ($a[0] -eq 'ps') {
        if ($a[-1] -like 'ancestor=*') {
            Assert-Test ($a -contains '-a') 'Cleanup did not check stopped containers'
            $ancestor = $a[-1].Substring(9)
            if ($f.mode -eq 'lookup-fail') { $global:LASTEXITCODE=1; return }
            if ($f.mode -eq 'tag-race') { $f.tags[$f.raceTag] = Get-FixtureImage 'external-change' }
            if ($f.rows.Values.image -contains $ancestor) { return 'container-using-image' }
            return
        }
        return ($f.rows.Values.id -join "`n")
    }
    if ($a[0] -eq 'inspect') {
        $row = @($f.rows.Values | Where-Object { $_.id -eq $a[-1] -or "hoj-master-$($_.service)-1" -eq $a[-1] })[0]
        if (!$row) { $global:LASTEXITCODE=1; return }
        if ($a[2] -like '*Config.Env*') { return '["BASE=base","SETTING=value"]' }
        if ($a[2] -like '*State.Health*') {
            if ($f.mode -in @('resume-fail','resume-only-fail') -and $f.resumed) { $global:LASTEXITCODE=1; return }
            return 'healthy'
        }
        if ($a[2] -eq '{{json .Config.Labels}}') {
            $files = @('compose.yaml','compose.dev.yaml','compose.rag.yaml','compose.video.yaml','compose.rag-rerank.yaml','compose.rag-context.yaml')
            if ($f.mode -eq 'unknown-overlay') { $files += 'unknown.yaml' }
            if ($f.mode -eq 'replay-overlay') { $files += 'compose.learning-replay.yaml' }
            return @{'com.docker.compose.project.config_files'=(($files | ForEach-Object { Join-Path $app $_ }) -join ',')} | ConvertTo-Json -Compress
        }
        Assert-Test ($a[2] -eq '{{json .}}') 'unexpected container inspect format'
        return @{Id=$row.id;Image=$row.image;State=@{Running=$row.running;Health=@{Status='healthy'}};Mounts=$row.mounts;
            Config=@{Labels=@{'com.docker.compose.service'=$row.service;'com.docker.compose.project'=$row.project}}} | ConvertTo-Json -Depth 12 -Compress
    }
    if ($a[0] -eq 'image') {
        if ($a[1] -eq 'ls') {
            Assert-Test ($a -contains '--no-trunc' -and $a[-1] -eq '{{.Repository}}:{{.Tag}} {{.ID}}') 'Unexpected tag inventory'
            foreach ($tag in $f.tags.Keys) { Write-Output "$tag $($f.tags[$tag])" }
            return
        }
        if ($a[1] -eq 'tag') {
            if ($f.mode -eq 'promotion-fail' -and $a[3] -like '*:previous') { $global:LASTEXITCODE=42; return }
            $f.tags[$a[3]]=if ($a[2] -like 'sha256:*') { $a[2] } else { $f.tags[$a[2]] }
            return
        }
        if ($a[1] -eq 'rm') {
            Assert-Test ($a.Count -eq 4 -and $a[2] -eq '--no-prune' -and $a[3] -like 'hoj-update-backup/*:*') 'Unsafe image removal'
            if ($f.mode -eq 'remove-fail') { $global:LASTEXITCODE=23; return }
            $f.tags.Remove($a[3])
            return
        }
        if ($a[1] -eq 'inspect') {
            if ($a[3] -like '*Config.Env*') { return '["BASE=base"]' }
            return $f.tags[$a[-1]]
        }
    }
    if ($a[0] -eq 'start' -or $a[0] -eq 'stop') {
        $row = @($f.rows.Values | Where-Object { $_.id -eq $a[-1] })[0]
        Assert-Test ($null -ne $row) 'attempted unknown container action'
        $row.running=($a[0] -eq 'start')
        if ($row.service -eq 'hoj-rag' -and $row.running) { $f.resumed=$true }
        return
    }
    Assert-Test ($a[0] -eq 'compose') ('unexpected docker command: '+($a -join ' '))
    $action = @($a | Where-Object { $_ -in @('config','stop','build','up') })[0]
    if ($action -eq 'config') {
        if ($a[-1] -eq 'json') { return $f.config | ConvertTo-Json -Depth 12 -Compress }
        return
    }
    $service=$a[-1]
    if ($action -eq 'stop') { $f.rows[$service].running=$false; return }
    if ($action -eq 'build') {
        $f.buildCount++
        if ($service -eq 'hoj-rag-identity') { $service='hoj-rag' }
        $tag=$f.config.services[$service].image
        if ($f.mode -ne 'unchanged') { $f.tags[$tag]=Get-FixtureImage "new-$service-$($f.buildCount)" }
        if ($f.mode -in @('build-fail','resume-fail') -or ($f.mode -eq 'build-second-fail' -and $f.buildCount -eq 2)) { $global:LASTEXITCODE=17 }
        return
    }
    Assert-Test ($action -eq 'up') 'unknown Compose action'
    $f.upCount++
    $row=$f.rows[$service]
    $row.id="replacement-$service-$($f.upCount)"
    $row.image=$f.tags[$f.config.services[$service].image]
    $row.running=$true
    if ($f.mode -eq 'up-all-fail' -or ($f.mode -eq 'up-fail' -and $f.upCount -eq 1)) { $global:LASTEXITCODE=19 }
}

function New-Fixture([string]$Mode) {
    $global:Fixture=@{mode=$Mode;calls=[Collections.Generic.List[object]]::new();rows=@{};tags=@{};buildCount=0;upCount=0;resumed=$false;config=@{services=@{};volumes=@{data=@{name='hoj-master_data'}}}}
    foreach ($name in @('hoj-backend','hoj-judgeserver','hoj-rag')) {
        $image=Get-FixtureImage "old-$name"
        $global:Fixture.rows[$name]=@{id="original-$name";image=$image;running=$true;service=$name;project='hoj-master';mounts=@(@{Type='volume';Destination='/data';Name='hoj-master_data';RW=$true})}
        $global:Fixture.tags["${name}:local"]=$image
        $global:Fixture.config.services[$name]=@{image="${name}:local";build=@{context='.'};environment=@{SETTING='value'};volumes=@(@{type='volume';source='data';target='/data';read_only=$false})}
    }
    $global:Fixture.config.services['hoj-rag'].Remove('build')
    $global:Fixture.config.services['hoj-rag-identity']=@{image='hoj-rag:local';build=@{context='.'}}
    if ($Mode -eq 'env-changed') { $global:Fixture.config.services['hoj-backend'].environment.SETTING='changed' }
    if ($Mode -eq 'up-all-fail') { $global:Fixture.rows['hoj-backend'].running=$false }
    if ($Mode -eq 'up-fail') { $global:Fixture.tags['hoj-backend:local']=Get-FixtureImage 'stale-tag-not-running-image' }
}

function Invoke-FixtureUpdate([hashtable]$Options = @{}, [bool]$ShouldFail = $false) {
    $failure=$null
    $messages=@()
    Assert-Test ((Get-Command docker).CommandType -eq 'Function') 'Docker substitute is not active'
    try { & $entry @Options -WaitTimeoutSeconds 30 6>&1 3>&1 | ForEach-Object { $messages += [string]$_ } }
    catch { $failure=$_ }
    Assert-Test (($null -ne $failure) -eq $ShouldFail) "$($global:Fixture.mode) failure expectation did not match: $failure"
    return @{error=$failure;messages=($messages -join "`n")}
}

function Run-Test([string]$Mode, [string[]]$Services, [bool]$Pause, [bool]$Planning, [bool]$ShouldFail) {
    New-Fixture $Mode
    Invoke-FixtureUpdate @{Service=$Services; PauseRag=$Pause; Plan=$Planning} $ShouldFail
}

$passed=[Collections.Generic.List[string]]::new()
try {
    Run-Test 'plan' @('hoj-backend') $true $true $false | Out-Null
    Assert-Test (@($global:Fixture.calls | Where-Object { $_ -contains 'build' -or $_ -contains 'stop' -or $_ -contains 'up' -or $_ -contains 'tag' -or $_ -contains 'rm' }).Count -eq 0) 'Plan mutated Docker'
    $passed.Add('plan performs no Docker mutations')

    Run-Test 'success' @('hoj-backend','hoj-judgeserver') $true $false $false | Out-Null
    $calls=$global:Fixture.calls
    $firstBuild=-1; $lastStop=-1
    for ($i=0;$i -lt $calls.Count;$i++) { if ($calls[$i] -contains 'stop') {$lastStop=$i}; if ($firstBuild -lt 0 -and $calls[$i] -contains 'build') {$firstBuild=$i} }
    Assert-Test ($lastStop -lt $firstBuild) 'A selected service was stopped after a build began'
    foreach ($call in @($calls | Where-Object { $_ -contains 'build' -or $_ -contains 'up' })) {
        Assert-Test ($call -contains '1') 'Compose parallel limit missing'
        Assert-Test (@($call | Where-Object { $_ -like '*compose*.yaml' }).Count -eq 6) 'Enabled overlay lost'
    }
    Assert-Test $global:Fixture.resumed 'Paused RAG was not resumed'
    foreach ($name in @('hoj-backend','hoj-judgeserver')) {
        Assert-Test ($global:Fixture.tags["hoj-update-backup/${name}:previous"] -eq (Get-FixtureImage "old-$name")) 'Rollback tag missing'
    }
    Assert-Test (!@($global:Fixture.tags.Keys -like '*:pending-*').Count) 'Successful update leaked pending backup'
    $passed.Add('all selected services stop before serial builds; six overlays and RAG resume retained')

    Run-Test 'replay-overlay' @('hoj-judgeserver') $false $false $false | Out-Null
    foreach ($call in @($global:Fixture.calls | Where-Object { $_[0] -eq 'compose' })) {
        Assert-Test (@($call -like '*compose.learning-replay.yaml').Count -eq 1) 'Active replay overlay not preserved'
        Assert-Test ($call -notcontains 'hoj-judge-replay') 'Updater targeted the replay container'
    }
    $passed.Add('active learning replay configuration is preserved without updating replay')

    Run-Test 'build-fail' @('hoj-backend','hoj-judgeserver') $true $false $true | Out-Null
    Assert-Test (@($global:Fixture.calls | Where-Object { $_ -contains 'build' }).Count -eq 1) 'Updated a later service after failure'
    Assert-Test (@($global:Fixture.calls | Where-Object { $_ -contains 'up' }).Count -eq 0) 'Replaced a service after build failure'
    foreach ($name in @('hoj-backend','hoj-judgeserver','hoj-rag')) {
        Assert-Test ($global:Fixture.rows[$name].running -and $global:Fixture.rows[$name].image -eq (Get-FixtureImage "old-$name")) 'Original service not restored'
    }
    $passed.Add('build failure restores original running containers and cancels later builds')

    Run-Test 'build-second-fail' @('hoj-backend','hoj-judgeserver') $false $false $true | Out-Null
    foreach ($name in @('hoj-backend','hoj-judgeserver')) {
        Assert-Test ($global:Fixture.tags["${name}:local"] -eq (Get-FixtureImage "old-$name") -and $global:Fixture.rows[$name].running) 'A successful earlier build tag was not restored'
    }
    Assert-Test ($global:Fixture.upCount -eq 0) 'Replaced a service despite later build failure'
    $passed.Add('second build failure restores tags already overwritten by an earlier build')

    Run-Test 'up-fail' @('hoj-backend') $false $false $true | Out-Null
    Assert-Test ($global:Fixture.rows['hoj-backend'].image -eq (Get-FixtureImage 'old-hoj-backend') -and $global:Fixture.rows['hoj-backend'].running) 'Overwritten image tag did not roll back'
    $passed.Add('failed replacement rolls back to the original image')

    Run-Test 'up-all-fail' @('hoj-backend') $false $false $true | Out-Null
    Assert-Test (!$global:Fixture.rows['hoj-backend'].running) 'Failed rollback left an initially stopped service running'
    $passed.Add('initially stopped state retained even when rollback readiness fails')

    $result=Run-Test 'resume-fail' @('hoj-backend') $true $false $true
    Assert-Test ($result.error.Exception.Message -like '*17*') 'RAG resume failure masked the build failure'
    Assert-Test ($result.messages -notlike '*Update succeeded*') 'Reported success before RAG recovery'
    $passed.Add('RAG resume failure preserves the primary build error and never reports success')

    Run-Test 'success' @('hoj-rag') $false $false $false | Out-Null
    Assert-Test (@($global:Fixture.calls | Where-Object { $_ -contains 'build' -and $_[-1] -eq 'hoj-rag-identity' }).Count -eq 1) 'Wrong RAG build target'
    Assert-Test (@($global:Fixture.calls | Where-Object { $_ -contains 'up' -and $_[-1] -eq 'hoj-rag-identity' }).Count -eq 0) 'Recreated identity service'
    $passed.Add('RAG builds the shared image without recreating the identity service')

    foreach ($mode in @('unknown-overlay','env-changed')) {
        Run-Test $mode @('hoj-backend') $false $false $true | Out-Null
        Assert-Test (@($global:Fixture.calls | Where-Object { $_ -contains 'stop' -or $_ -contains 'build' -or $_ -contains 'up' }).Count -eq 0) 'Invalid preflight mutated services'
        $passed.Add("$mode rejected before service mutation")
    }
    $prefix='hoj-update-backup/hoj-backend:'
    $previous=$prefix+'previous'
    $legacy=$prefix+'41bc4c295818450e82368f3035c51583'
    $manual=$prefix+'before-manual-test'
    $ragBackup='hoj-update-backup/hoj-rag:41bc4c295818450e82368f3035c51583'
    $archive=$prefix+'history-202611291230000000000-'
    $old=Get-FixtureImage 'old-hoj-backend'
    $other=Get-FixtureImage 'historical'
    $latest=Get-FixtureImage 'new-hoj-backend-1'

    New-Fixture 'success'
    Invoke-FixtureUpdate | Out-Null
    Invoke-FixtureUpdate | Out-Null
    Assert-Test ($global:Fixture.tags[$previous] -eq $latest) 'Second update kept the wrong rollback image'
    Assert-Test (@($global:Fixture.tags.Keys -like "$prefix*").Count -eq 1) 'Default retention did not remove obsolete tags'
    Assert-Test ($global:Fixture.tags['hoj-backend:local'] -eq (Get-FixtureImage 'new-hoj-backend-2')) 'Active tag changed during rotation'
    $passed.Add('A to B to C keeps C active and B as the sole rollback')

    New-Fixture 'success'
    1..3 | ForEach-Object { Invoke-FixtureUpdate @{KeepBackups=2} | Out-Null }
    $archives=@($global:Fixture.tags.Keys -like "$prefix*history-*")
    Assert-Test ($archives.Count -eq 1 -and $global:Fixture.tags[$archives[0]] -eq $latest) 'KeepBackups=2 retained the wrong generation'
    Assert-Test ($global:Fixture.tags[$previous] -eq (Get-FixtureImage 'new-hoj-backend-2')) 'Incorrect previous pointer'
    $passed.Add('custom retention keeps the newest distinct generations')

    New-Fixture 'unchanged'
    $global:Fixture.tags[$previous]=$other
    Invoke-FixtureUpdate | Out-Null
    Assert-Test ($global:Fixture.tags[$previous] -eq $other -and @($global:Fixture.tags.Keys -like "$prefix*").Count -eq 1) 'No-op lost previous version or leaked tags'
    $passed.Add('identical rebuild keeps the last different rollback version')

    New-Fixture 'success'
    $global:Fixture.tags[$previous]=$other
    $global:Fixture.tags[$legacy]=Get-FixtureImage 'legacy'
    $global:Fixture.tags[$manual]=$other
    $global:Fixture.tags[$ragBackup]=$other
    $global:Fixture.tags['hoj-backend:manual-alias']=$other
    $global:Fixture.tags[$archive+$old.Substring(7)]=$other
    Invoke-FixtureUpdate @{SkipCleanup=$true} | Out-Null
    Assert-Test ($global:Fixture.tags[$previous] -eq $old -and $global:Fixture.tags[$legacy]) 'SkipCleanup did not keep history or rotate previous'
    Assert-Test (!@($global:Fixture.calls | Where-Object {$_ -contains 'rm'}).Count) 'SkipCleanup removed tags'
    $passed.Add('SkipCleanup rotates without removing tags')

    $global:Fixture.calls.Clear()
    $result=Invoke-FixtureUpdate @{CleanupOnly=$true;Plan=$true}
    Assert-Test ($result.messages.Contains("Would remove backup tag $legacy")) 'Preview missed legacy backup'
    Assert-Test (!@($global:Fixture.calls | Where-Object {$_[0] -eq 'compose' -or $_ -contains 'rm' -or $_ -contains 'tag'}).Count) 'Cleanup preview performed mutations or required Compose'
    $passed.Add('cleanup preview lists exact tags without mutating Docker')
    Invoke-FixtureUpdate @{CleanupOnly=$true} | Out-Null
    Assert-Test (!$global:Fixture.tags[$legacy] -and $global:Fixture.tags[$manual] -and $global:Fixture.tags[$ragBackup]) 'Incorrect ownership filter'
    Assert-Test ($global:Fixture.tags['hoj-backend:manual-alias'] -eq $other -and $global:Fixture.tags[$archive+$old.Substring(7)] -eq $other) 'Unexpected tag or mismatched history ID removed'
    Assert-Test (!@($global:Fixture.calls | Where-Object {$_[0] -in @('compose','start','stop') -or $_ -contains 'tag'}).Count) 'CleanupOnly updated services'
    $global:Fixture.calls.Clear()
    Invoke-FixtureUpdate @{CleanupOnly=$true} | Out-Null
    Assert-Test (!@($global:Fixture.calls | Where-Object {$_ -contains 'rm'}).Count) 'Repeated cleanup was not idempotent'
    $passed.Add('standalone cleanup respects ownership, other services, aliases and idempotence')

    New-Fixture 'success'
    $global:Fixture.tags[$legacy]=$other
    Invoke-FixtureUpdate @{CleanupOnly=$true} | Out-Null
    Assert-Test ($global:Fixture.tags[$legacy] -eq $other) 'Removed legacy recovery without a verified replacement'
    $global:Fixture.tags[$previous]=$latest
    Invoke-FixtureUpdate @{CleanupOnly=$true;KeepBackups=2} | Out-Null
    Assert-Test ($global:Fixture.tags[$legacy] -eq $other) 'Guessed legacy recency without enough newer versions'
    $passed.Add('legacy GUIDs are kept until sufficient managed replacements exist')

    New-Fixture 'build-fail'
    Invoke-FixtureUpdate @{} $true | Out-Null
    Invoke-FixtureUpdate @{} $true | Out-Null
    Assert-Test (@($global:Fixture.tags.Keys -like "$prefix*pending-*").Count -eq 1) 'Repeated failure leaked temporary tags'
    $orphan=$prefix+'pending-'+$other.Substring(7)
    $global:Fixture.tags[$orphan]=$other
    $global:Fixture.mode='success'
    Invoke-FixtureUpdate | Out-Null
    Assert-Test ($global:Fixture.tags[$orphan] -eq $other -and $global:Fixture.tags[$previous] -eq $old) 'Unconfirmed recovery was lost'
    $passed.Add('retries reuse pending tags and keep isolated recovery images')

    New-Fixture 'success'
    $collision=$prefix+'pending-'+$old.Substring(7)
    $global:Fixture.tags[$collision]=$other
    Invoke-FixtureUpdate @{} $true | Out-Null
    Assert-Test ($global:Fixture.tags[$collision] -eq $other -and $global:Fixture.buildCount -eq 0) 'Unexpected pending tag was overwritten'
    $passed.Add('a mismatched pending tag aborts before service changes')

    New-Fixture 'success'
    $global:Fixture.tags[$previous]=$latest
    $global:Fixture.tags[$legacy]=$other
    $held=[IO.File]::Open((Join-Path ([IO.Path]::GetTempPath()) 'hoj-master-local-update.lock'),'OpenOrCreate','ReadWrite','None')
    try {
        Invoke-FixtureUpdate @{CleanupOnly=$true} $true | Out-Null
        Assert-Test ($global:Fixture.tags[$legacy] -eq $other) 'Concurrent cleanup removed a backup'
    } finally { $held.Dispose() }
    $passed.Add('cleanup-only respects the active updater lock')

    New-Fixture 'success'
    $global:Fixture.tags[$legacy]=$other
    $global:Fixture.tags[$previous]=$latest
    $global:Fixture.rows['worker']=@{id='outside-project';image=$other;running=$false}
    $global:Fixture.tags[$archive+$old.Substring(7)]=$old
    Invoke-FixtureUpdate @{CleanupOnly=$true} | Out-Null
    Assert-Test ($global:Fixture.tags[$legacy] -and $global:Fixture.tags[$archive+$old.Substring(7)]) 'Stopped container or local image was not protected'
    $passed.Add('a stopped container in another project and the local tag protect images')

    New-Fixture 'success'
    $global:Fixture.tags[$previous]=$other
    $result=Invoke-FixtureUpdate @{Plan=$true}
    Assert-Test ($result.messages.Contains('Would remove backup tag') -and $result.messages.Contains($other)) 'Update plan missed projected expiry'
    Assert-Test ($global:Fixture.tags[$previous] -eq $other -and $global:Fixture.buildCount -eq 0) 'Plan rotated an actual backup'
    $passed.Add('normal plan projects retirement of the displaced rollback')

    foreach ($mode in 'build-second-fail','up-fail','resume-only-fail') {
        New-Fixture $mode
        $global:Fixture.tags[$previous]=$other
        Invoke-FixtureUpdate @{Service=@('hoj-backend','hoj-judgeserver'); PauseRag=$true} $true | Out-Null
        Assert-Test ($global:Fixture.tags[$previous] -eq $other -and $global:Fixture.tags[$prefix+'pending-'+$old.Substring(7)] -eq $old) 'Failed update lost recovery tags'
        Assert-Test (!@($global:Fixture.calls | Where-Object {$_ -contains 'rm'}).Count) 'Cleanup ran after a failure'
        $passed.Add("$mode prevents rotation and retains recovery tags")
    }

    foreach ($mode in 'remove-fail','promotion-fail','lookup-fail','tag-race') {
        New-Fixture $mode
        $global:Fixture.tags[$previous]=$other
        $global:Fixture.tags[$legacy]=Get-FixtureImage 'earlier'
        $global:Fixture.raceTag=$legacy
        $result=Invoke-FixtureUpdate
        Assert-Test ($result.messages.Contains('backup rotation was incomplete') -and $result.messages.Contains('Update succeeded')) 'Missing cleanup warning or success status'
        Assert-Test ($global:Fixture.upCount -eq 1 -and $global:Fixture.rows['hoj-backend'].image -eq $latest) 'Cleanup error rolled back a successful update'
        Assert-Test ($global:Fixture.tags[$legacy]) 'Cleanup deleted an unverified backup'
        if ($mode -eq 'promotion-fail') {
            Assert-Test ($global:Fixture.tags[$previous] -eq $other -and $global:Fixture.tags[$prefix+'pending-'+$old.Substring(7)] -eq $old) 'Promotion failed without fallback'
        }
        $passed.Add("$mode preserves the new deployment and warns about incomplete cleanup")
    }

    New-Fixture 'success'
    foreach ($bad in @(@{KeepBackups=0},@{CleanupOnly=$true;SkipCleanup=$true},@{CleanupOnly=$true;PauseRag=$true})) {
        Invoke-FixtureUpdate $bad $true | Out-Null
    }
    Assert-Test (!$global:Fixture.calls.Count) 'Invalid option reached Docker'
    $passed.Add('invalid retention and incompatible options fail before Docker access')
    Write-Output ($passed | ConvertTo-Json)
    Write-Output "Passed $($passed.Count) lifecycle tests; no actual Docker process was invoked."
} finally {
    $resolved=[IO.Path]::GetFullPath($testRoot)
    $temp=[IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\','/')+[IO.Path]::DirectorySeparatorChar
    if (!$resolved.StartsWith($temp,[StringComparison]::OrdinalIgnoreCase) -or !(Split-Path -Leaf $resolved).StartsWith('hoj-update-test-')) { throw 'Unsafe fixture cleanup path' }
    Remove-Item -LiteralPath $resolved -Recurse -Force
}
