# Only update.ps1 owns these tags. Never infer backup age from the build time
# of an image, which may be shared by several unrelated tags.
function Get-HojImageTags {
    $tags = [hashtable]::new([StringComparer]::Ordinal)
    $rows = Invoke-HojDocker -Capture -Arguments @('image', 'ls', '--no-trunc', '--format', '{{.Repository}}:{{.Tag}} {{.ID}}')
    foreach ($line in ($rows -split '\r?\n')) {
        if ($line -cnotmatch '^(hoj-update-backup/)?hoj-(backend|judgeserver|rag):') { continue }
        if ($line -cnotmatch '^(\S+) (sha256:[a-f0-9]{64})$') { throw 'Unexpected HOJ image listing. No cleanup performed.' }
        $tags.Add($Matches[1], $Matches[2])
    }
    return $tags
}

function Set-HojBackupTag([string]$Image, [string]$Tag) {
    Invoke-HojDocker -Arguments @('image', 'tag', $Image, $Tag)
    $actual = Invoke-HojDocker -Capture -Arguments @('image', 'inspect', '--format', '{{.Id}}', $Tag)
    if ($actual -cne $Image) { throw "Backup tag verification failed for $Tag" }
}

function New-HojPendingBackup([string]$Name, [string]$Image, [hashtable]$Tags) {
    if ($Image -cnotmatch '^sha256:([0-9a-f]{64})$') { throw "Invalid source image for $Name" }
    # Retrying a failed update of the same container reuses its recovery tag.
    $tag = 'hoj-update-backup/{0}:pending-{1}' -f $Name, $Matches[1]
    if ($Tags.ContainsKey($tag) -and $Tags[$tag] -cne $Image) { throw "Unexpected image for $tag" }
    Set-HojBackupTag -Image $Image -Tag $tag
    return $tag
}

function Get-HojExpiredBackupTags([hashtable]$Tags, [string]$Name, [int]$Keep) {
    $prefix = "hoj-update-backup/$Name" + ':'
    $previous = $Tags[$prefix + 'previous']
    $local = $Tags[$Name + ':local']
    $retained = @{}
    $anchors = @{}
    if ($local) { $anchors[$local] = $true }
    if ($previous) {
        $anchors[$previous] = $true
        if ($previous -cne $local) { $retained[$previous] = $true }
    }
    $expired = @()
    $pending = @()
    $legacy = @()
    foreach ($tag in @($Tags.Keys | Where-Object { $_.StartsWith($prefix, [StringComparison]::Ordinal) } | Sort-Object -Descending)) {
        $suffix = $tag.Substring($prefix.Length)
        $id = $Tags[$tag]
        if ($suffix -ceq ('pending-' + $id.Substring(7))) {
            $pending += $tag
        } elseif ($suffix -cmatch '^history-[0-9]{21}-([a-f0-9]{64})$' -and $Matches[1] -ceq $id.Substring(7)) {
            $anchors[$id] = $true
            if (!$previous -or $id -ceq $local) { continue }
            if ($retained.ContainsKey($id) -or $retained.Count -ge $Keep) { $expired += $tag }
            else { $retained[$id] = $true }
        } elseif ($suffix -cmatch '^[a-f0-9]{12}4[a-f0-9]{3}[89ab][a-f0-9]{15}$') {
            # Legacy Guid.NewGuid().ToString("N") tags carry no chronological information.
            if ($id -cne $local) { $legacy += $tag }
        }
    }
    # Drop temporary aliases before old history, and only if the image has a
    # stable reference. Leave interrupted recovery without such a reference alone.
    foreach ($tag in $pending) { if ($anchors.ContainsKey($Tags[$tag])) { $tag } }
    $expired
    if ($previous -and $retained.Count -ge $Keep) { $legacy }
}

function Invoke-HojBackupRetention {
    param([string[]]$Services, [int]$Keep, [hashtable]$Original = @{}, [switch]$Preview, [switch]$SkipRemoval)
    $tags = Get-HojImageTags
    $stamp = [DateTime]::UtcNow.ToString('yyyyMMddHHmmssfffffff', [Globalization.CultureInfo]::InvariantCulture)
    # Preserve every displaced pointer before replacing it. Do not delete any
    # backups until every service has a verified new rollback reference.
    foreach ($name in $Services) {
        if (!$Original.ContainsKey($name)) { continue }
        $repo = "hoj-update-backup/$name"
        $previous = $repo + ':previous'
        $old = $Original[$name].image
        if ($tags[$previous] -ceq $old) { continue }
        if ($tags.ContainsKey($previous)) {
            $displaced = $tags[$previous]
            $archive = $repo + ':history-' + $stamp + '-' + $displaced.Substring(7)
            if (!$Preview) { Set-HojBackupTag -Image $displaced -Tag $archive }
            $tags[$archive] = $displaced
        }
        if (!$Preview) { Set-HojBackupTag -Image $old -Tag $previous }
        $tags[$previous] = $old
        if ($Preview) { $tags.Remove($name + ':local') }
        Write-Host "Rollback target $previous -> $old"
    }
    if ($SkipRemoval) {
        Write-Host 'Skipping removal of backup tags.'
        return
    }

    foreach ($name in $Services) {
        $prefix = "hoj-update-backup/$name" + ':'
        $previous = $prefix + 'previous'
        $local = $name + ':local'
        $candidates = @(Get-HojExpiredBackupTags -Tags $tags -Name $name -Keep $Keep)
        if (!$candidates) { Write-Host "No expired backup tags for $name." }
        foreach ($tag in $candidates) {
            $id = $tags[$tag]
            $temporary = $tag.StartsWith($prefix + 'pending-', [StringComparison]::Ordinal)
            if (!$temporary) {
                # Include stopped containers, other projects and dependent images.
                $inUse = Invoke-HojDocker -Capture -Arguments @('ps', '-a', '--quiet', '--no-trunc', '--filter', "ancestor=$id")
                if ($inUse) { Write-Host "Protected by a container: $tag"; continue }
            }
            if ($Preview) { Write-Host "Would remove backup tag $tag ($id)"; continue }
            $live = Get-HojImageTags
            if ($live[$tag] -cne $id -or $live[$previous] -cne $tags[$previous] -or $live[$local] -cne $tags[$local]) {
                throw "Image references changed during cleanup of $tag. Retry with -CleanupOnly -Plan."
            }
            if ($temporary -and !@($live.Keys | Where-Object {
                $_ -cne $tag -and ($_ -ceq $local -or $_.StartsWith($prefix, [StringComparison]::Ordinal)) -and $live[$_] -ceq $id
            }).Count) { throw "No other reference for $tag" }
            Invoke-HojDocker -Arguments @('image', 'rm', '--no-prune', $tag)
            Write-Host "Removed backup tag $tag"
        }
    }
}
