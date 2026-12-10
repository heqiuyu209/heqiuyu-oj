param([string]$Python = 'python')
$ErrorActionPreference = 'Stop'
$ratingScriptRoot = $PSScriptRoot
$ratingDataDir = Join-Path $ratingScriptRoot 'data/demo'
$ratingOutputDir = Join-Path $ratingScriptRoot 'artifacts/demo'

function Invoke-RatingPython {
    param([string[]]$PythonArguments)
    & $Python @PythonArguments
    if ($LASTEXITCODE -ne 0) { throw "Rating command exited with code $LASTEXITCODE" }
}

Invoke-RatingPython -PythonArguments @((Join-Path $ratingScriptRoot 'generate_demo.py'), '--out', $ratingDataDir)
Invoke-RatingPython -PythonArguments @((Join-Path $ratingScriptRoot 'rating_model.py'), 'train', '--events',
    (Join-Path $ratingDataDir 'events.csv'), '--cutoff', '2026-01-21T00:00:00Z', '--out', $ratingOutputDir)
Invoke-RatingPython -PythonArguments @((Join-Path $ratingScriptRoot 'rating_model.py'), 'calibrate', '--contests',
    (Join-Path $ratingDataDir 'contests.csv'), '--train-end', '2026-01-11T00:00:00Z',
    '--validation-end', '2026-01-21T00:00:00Z', '--out', $ratingOutputDir)
Invoke-RatingPython -PythonArguments @((Join-Path $ratingScriptRoot 'rating_model.py'), 'predict', '--model',
    (Join-Path $ratingOutputDir 'problem-model.json'), '--pid', 'demo-task-08', '--rating', '1400')
Write-Output "Synthetic demo completed. Artifacts: $ratingOutputDir"
