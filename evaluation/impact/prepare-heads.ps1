<#
.SYNOPSIS
Creates the head commit of every mutation patch, for the impact evaluation (M5 step 12, ADR-0011).

.DESCRIPTION
For each NN-<slug>.patch in -PatchDir, in name order, the script builds a commit whose parent is -Sha and whose
tree is -Sha's tree with the patch applied. It then points refs/devmind-impact/iNN at that commit. It uses git
plumbing only: a temporary index (read-tree, apply --cached, write-tree, then commit-tree). The working tree,
the real index, HEAD and the branches are never touched, so the target clone may be the one DevMind indexes
(D:\dev\targets\spring-petclinic-rest).

Commits are deterministic: same parent, tree, fixed author and committer (name, email, date), fixed message,
and no signature. The same patch therefore gives the same SHA in every clone. The dataset records each SHA as
headCommit, and -Check compares against it.

A patch that doesn't apply stops the script. Running it again moves each ref to the same commit, so it is safe
to repeat.

.EXAMPLE
.\prepare-heads.ps1 -TargetPath D:\dev\targets\spring-petclinic-rest -Sha 5180cc9bd0163393c4e628bedc1bc4c27cfaab1b
.\prepare-heads.ps1 -TargetPath <clone> -Sha <sha> -Check ..\datasets\impact-petclinic-rest.yaml
#>
param(
    [Parameter(Mandatory)][string]$TargetPath,
    [Parameter(Mandatory)][string]$Sha,
    [string]$PatchDir = (Join-Path $PSScriptRoot 'petclinic-rest'),
    # Prepare only the patches whose names start with one of these (e.g. 03, 07-delete-pet-status).
    [string[]]$Only = @(),
    # A dataset whose headCommit values must match the commits made; a mismatch fails the script.
    [string]$Check = ''
)
$ErrorActionPreference = 'Stop'

function Invoke-Git {
    param([Parameter(ValueFromRemainingArguments)][string[]]$GitArgs)
    $out = & git @GitArgs
    if ($LASTEXITCODE -ne 0) { throw "git $($GitArgs -join ' ') failed with exit code $LASTEXITCODE" }
    return $out
}

$patches = @(Get-ChildItem -Path $PatchDir -Filter '*.patch' | Sort-Object Name)
if ($Only.Count -gt 0) {
    $patches = @($patches | Where-Object { $name = $_.Name; @($Only | Where-Object { $name.StartsWith($_) }).Count -gt 0 })
}
if ($patches.Count -eq 0) { throw "No patches in $PatchDir" }

$expected = @{}
if ($Check) {
    # The dataset is ours and flat: read `- id: iNN` and the `headCommit:` that follows it.
    $id = $null
    foreach ($line in Get-Content -LiteralPath $Check -Encoding UTF8) {
        if ($line -match '^\s*-\s*id:\s*(i\d+)\s*$') { $id = $Matches[1] }
        elseif ($line -match '^\s*headCommit:\s*"?([0-9a-f]{40})"?\s*$' -and $id) { $expected[$id] = $Matches[1] }
    }
}

# Fixed identity and dates make the commits reproducible; the date is the day the patches' base was pinned.
$identity = @{
    GIT_AUTHOR_NAME = 'DevMind evaluation'; GIT_AUTHOR_EMAIL = 'evaluation@devmind.local'
    GIT_COMMITTER_NAME = 'DevMind evaluation'; GIT_COMMITTER_EMAIL = 'evaluation@devmind.local'
    GIT_AUTHOR_DATE = '2026-12-15T00:00:00+0000'; GIT_COMMITTER_DATE = '2026-12-15T00:00:00+0000'
}
$saved = @{}
foreach ($name in @($identity.Keys) + 'GIT_INDEX_FILE') { $saved[$name] = [Environment]::GetEnvironmentVariable($name) }
$index = Join-Path ([IO.Path]::GetTempPath()) ("devmind-impact-" + [Guid]::NewGuid().ToString('N') + '.index')

Push-Location $TargetPath
$mismatches = 0
try {
    $base = (Invoke-Git rev-parse --verify "$Sha^{commit}").Trim()
    foreach ($name in $identity.Keys) { [Environment]::SetEnvironmentVariable($name, $identity[$name]) }
    $env:GIT_INDEX_FILE = $index
    foreach ($patch in $patches) {
        if ($patch.BaseName -notmatch '^(\d+)-(.+)$') { throw "Patch name $($patch.Name) isn't NN-<slug>.patch" }
        $id = 'i' + $Matches[1]
        $slug = $Matches[2]
        Invoke-Git read-tree $base | Out-Null
        Invoke-Git apply --cached --whitespace=nowarn $patch.FullName | Out-Null
        $tree = (Invoke-Git write-tree).Trim()
        $commit = (Invoke-Git commit-tree --no-gpg-sign $tree -p $base -m "devmind-impact ${id}: $slug").Trim()
        Invoke-Git update-ref "refs/devmind-impact/$id" $commit | Out-Null
        $status = ''
        if ($Check) {
            if (-not $expected.ContainsKey($id)) { $status = ' (not in the dataset)'; $mismatches++ }
            elseif ($expected[$id] -ne $commit) { $status = " (dataset has $($expected[$id]))"; $mismatches++ }
            else { $status = ' (matches the dataset)' }
        }
        Write-Host "${id}: $commit refs/devmind-impact/$id$status"
    }
}
finally {
    foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name]) }
    Remove-Item -LiteralPath $index -ErrorAction SilentlyContinue
    Pop-Location
}
if ($mismatches -gt 0) { throw "$mismatches head commit(s) differ from $Check" }
