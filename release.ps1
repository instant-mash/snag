<#
.SYNOPSIS
  Applies the latest changed-files zip, commits, tags the next version, and pushes so GitHub
  builds and publishes the release.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\release.ps1 -Message "Floating download icon"

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\release.ps1 -Message "Big update" -Bump minor

.EXAMPLE
  # Release even if nothing changed (makes the next version from the current code):
  powershell -ExecutionPolicy Bypass -File .\release.ps1 -Force

.EXAMPLE
  # Rebuild the latest version instead of making a new one (e.g. after a cancelled or failed
  # build); its APKs get replaced:
  powershell -ExecutionPolicy Bypass -File .\release.ps1 -Overwrite

.EXAMPLE
  # No zip this time (you edited files yourself):
  powershell -ExecutionPolicy Bypass -File .\release.ps1 -Message "Tweak" -NoZip
#>
param(
    [string]$Message = "",
    [ValidateSet("patch", "minor", "major")]
    [string]$Bump = "patch",
    [string]$Zip = "",
    [switch]$NoZip,
    # Release even when the zip changes nothing.
    [switch]$Force,
    # Reuse the latest version tag (move it to the current commit) instead of bumping.
    [switch]$Overwrite,
    [string]$Branch = "main"
)

$ErrorActionPreference = "Stop"

function Fail($text) {
    Write-Host "`n$text" -ForegroundColor Red
    exit 1
}

function Invoke-Git {
    & git @args
    if ($LASTEXITCODE -ne 0) { Fail "git $($args -join ' ') failed (exit $LASTEXITCODE)." }
}

# Run from the repo root, wherever the script is called from.
$root = (& git -C $PSScriptRoot rev-parse --show-toplevel 2>$null)
if (-not $root) { Fail "Put release.ps1 inside your Snag folder and run it from there." }
Set-Location $root

$current = (& git rev-parse --abbrev-ref HEAD).Trim()
if ($current -ne $Branch) { Fail "You're on branch '$current'. Switch with: git checkout $Branch" }

# Stop if a previous git am / merge was left half-done.
if ((Test-Path ".git\rebase-apply") -or (Test-Path ".git\MERGE_HEAD")) {
    Fail "A previous patch or merge is unfinished. Run 'git am --abort' (or 'git merge --abort') first."
}

Write-Host "Syncing with GitHub..." -ForegroundColor Cyan
Invoke-Git fetch origin --quiet
Invoke-Git pull --ff-only --quiet origin $Branch

# Find the highest vX.Y.Z tag in your GitHub repo.
$remoteTags = @(
    @(& git ls-remote --tags --refs origin) |
        ForEach-Object { ($_ -split "`t")[1] -replace '^refs/tags/', '' }
)
if ($LASTEXITCODE -ne 0) { Fail "Couldn't read tags from GitHub (git ls-remote failed)." }
$versions = @(
    $remoteTags |
        Where-Object { $_ -match '^v(\d+)\.(\d+)\.(\d+)$' } |
        ForEach-Object { [version]($_.Substring(1)) } |
        Sort-Object -Descending
)
$latest = if ($versions.Count -gt 0) { $versions[0] } else { [version]"1.0.0" }
$latestText = if ($versions.Count -gt 0) { "v$latest" } else { "(none)" }
if ($Overwrite) {
    if ($versions.Count -eq 0) { Fail "There's no version on GitHub yet to overwrite." }
    $tag = "v$latest"
    Write-Host "Latest tag: $latestText   Rebuilding: $tag (overwrite)" -ForegroundColor Yellow
} else {
    switch ($Bump) {
        "major" { $next = [version]::new($latest.Major + 1, 0, 0) }
        "minor" { $next = [version]::new($latest.Major, $latest.Minor + 1, 0) }
        default { $next = [version]::new($latest.Major, $latest.Minor, $latest.Build + 1) }
    }
    $tag = "v$next"
    if ($remoteTags -contains $tag) { Fail "Tag $tag already exists on GitHub." }
    # A local-only tag with this name (never pushed) is stale; remove it so ours can be made.
    if (@(& git tag --list $tag).Count -gt 0) { & git tag -d $tag | Out-Null }
    Write-Host "Latest tag: $latestText   Next tag: $tag" -ForegroundColor Cyan
}

# Apply the newest changed-files zip from Downloads.
if (-not $NoZip) {
    if (-not $Zip) {
        $downloads = Join-Path $env:USERPROFILE "Downloads"
        $found = Get-ChildItem -Path $downloads -Filter "snag-files*.zip" -ErrorAction SilentlyContinue |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if (-not $found) { Fail "No snag-files*.zip in $downloads. Pass -Zip <path> or use -NoZip." }
        $Zip = $found.FullName
    }
    if (-not (Test-Path $Zip)) { Fail "Zip not found: $Zip" }
    Write-Host "Applying $Zip" -ForegroundColor Cyan
    Expand-Archive -Force -Path $Zip -DestinationPath $root
    # The zip lists files that were removed from the project; delete them too.
    $deletedList = Join-Path $root ".deleted-files.txt"
    if (Test-Path $deletedList) {
        Get-Content $deletedList | Where-Object { $_.Trim() } | ForEach-Object {
            $target = Join-Path $root ($_.Trim() -replace '/', '\')
            if (Test-Path $target) {
                Remove-Item -Force $target
                Write-Host "Removed $($_.Trim())" -ForegroundColor Yellow
            }
        }
        Remove-Item -Force $deletedList
    }
}

Invoke-Git add -A
& git diff --cached --quiet
$hasChanges = ($LASTEXITCODE -ne 0)
if (-not $hasChanges -and -not ($Force -or $Overwrite)) {
    Fail ("Nothing changed, so no release was made. (Was this zip already applied?)`n" +
        "Use -Force to release the current code as $tag anyway, or -Overwrite to rebuild $latestText.")
}

if ($hasChanges) {
    Write-Host "`nFiles in this release:" -ForegroundColor Cyan
    & git diff --cached --name-status
    if (-not $Message) { $Message = "Release $tag" }
    Invoke-Git commit --quiet -m $Message
} else {
    Write-Host "`nNo file changes; using the current commit." -ForegroundColor Yellow
}

if ($Overwrite) {
    # Point the tag at this commit, then delete it on GitHub and push it again. Re-pushing always
    # starts a new build (even if the tag didn't move, e.g. after a cancelled build), and the
    # release workflow replaces that release's APKs.
    Invoke-Git tag -f $tag
    Write-Host "`nPushing $Branch and re-pushing $tag..." -ForegroundColor Cyan
    Invoke-Git push --quiet origin $Branch
    Invoke-Git push --quiet origin ":refs/tags/$tag"
    Invoke-Git push --quiet origin "refs/tags/$tag"
} else {
    Invoke-Git tag $tag
    Write-Host "`nPushing $Branch and $tag..." -ForegroundColor Cyan
    Invoke-Git push --quiet origin $Branch $tag
}

$remote = (& git remote get-url origin).Trim() -replace '\.git$', '' -replace '^git@github\.com:', 'https://github.com/'
Write-Host "`nDone. $tag is building:" -ForegroundColor Green
Write-Host "  $remote/actions"
Write-Host "When it's green, the APKs will be at:"
Write-Host "  $remote/releases/tag/$tag"
