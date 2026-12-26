<#
.SYNOPSIS
Records the impact ground truth: the tests each mutation patch makes fail (M5 step 10, ADR-0011).

.DESCRIPTION
For each NN-<slug>.patch in -PatchDir, in name order:
  1. resets the target clone to -Sha and applies the patch;
  2. runs the target's tests (`mvnw -q test`); failures are expected;
  3. writes the failing tests, one `fully.qualified.Class#method` per line and sorted, to NN-<slug>.failing.txt.

The target clone must be clean: the script checks out -Sha (detached), and between patches it discards
tracked changes and removes untracked files. At the end it returns the clone to the branch or commit it was on.
Use a scratch clone (`git clone <target> <scratch>`) if the target is in use.

A patch that doesn't apply, or a run that leaves no Surefire reports (e.g. a compile error), stops the
script, and no .failing.txt is written for it.

.EXAMPLE
.\record.ps1 -TargetPath D:\dev\targets\spring-petclinic-rest -Sha 5180cc9bd0163393c4e628bedc1bc4c27cfaab1b -Offline
.\record.ps1 -TargetPath <scratch clone> -Sha <sha> -Only 03-jdbc-owner-page-order
#>
param(
    [Parameter(Mandatory)][string]$TargetPath,
    [Parameter(Mandatory)][string]$Sha,
    [string]$PatchDir = (Join-Path $PSScriptRoot 'petclinic-rest'),
    # Record only the patches whose names start with one of these (e.g. 03, 07-delete-pet-status).
    [string[]]$Only = @(),
    # Run Maven offline (-o), with the dependencies already in the local repository.
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object System.Text.UTF8Encoding($false)

function Invoke-Git {
    param([Parameter(ValueFromRemainingArguments)][string[]]$GitArgs)
    & git @GitArgs
    if ($LASTEXITCODE -ne 0) { throw "git $($GitArgs -join ' ') failed with exit code $LASTEXITCODE" }
}

function Reset-Target {
    Invoke-Git checkout --quiet -- .
    Invoke-Git clean -fdq
}

$patches = @(Get-ChildItem -Path $PatchDir -Filter '*.patch' | Sort-Object Name)
if ($Only.Count -gt 0) {
    $patches = @($patches | Where-Object { $name = $_.Name; @($Only | Where-Object { $name.StartsWith($_) }).Count -gt 0 })
}
if ($patches.Count -eq 0) { throw "No patches to record in $PatchDir" }

Push-Location $TargetPath
try {
    if (git status --porcelain) { throw "$TargetPath has uncommitted changes or untracked files; use a clean clone" }
    $original = git symbolic-ref --quiet --short HEAD
    if (-not $original) { $original = git rev-parse HEAD }
    Invoke-Git checkout --quiet $Sha

    $mavenArgs = @('-q', 'test')
    if ($Offline) { $mavenArgs = @('-o') + $mavenArgs }
    $reports = Join-Path $TargetPath 'target\surefire-reports'

    foreach ($patch in $patches) {
        Reset-Target
        Invoke-Git apply --whitespace=nowarn $patch.FullName
        if (Test-Path $reports) { Remove-Item -Recurse -Force $reports }

        $started = Get-Date
        # Failing tests fail the build: expected. Under 'Stop', Windows PowerShell 5.1 would turn Maven's
        # redirected stderr into a terminating error.
        $ErrorActionPreference = 'Continue'
        & .\mvnw.cmd @mavenArgs 2>&1 | Out-Null
        $ErrorActionPreference = 'Stop'
        $seconds = [int]((Get-Date) - $started).TotalSeconds

        $xml = @(Get-ChildItem -Path $reports -Filter 'TEST-*.xml' -ErrorAction SilentlyContinue)
        if ($xml.Count -eq 0) { throw "$($patch.Name): no Surefire reports; does the patched code compile?" }
        $failed = @(Select-Xml -Path $xml.FullName -XPath '//testcase[failure or error]' |
            ForEach-Object { "$($_.Node.classname)#$($_.Node.name)" } | Sort-Object -Unique)
        $total = @(Select-Xml -Path $xml.FullName -XPath '//testcase').Count

        $out = [IO.Path]::ChangeExtension($patch.FullName, '.failing.txt')
        $text = if ($failed.Count -gt 0) { ($failed -join "`n") + "`n" } else { '' }
        [IO.File]::WriteAllText($out, $text, $utf8)
        Write-Host ('{0}: {1} of {2} failing ({3} s)' -f $patch.Name, $failed.Count, $total, $seconds)
    }
}
finally {
    Reset-Target
    if ($original) { Invoke-Git checkout --quiet $original }
    Pop-Location
}
