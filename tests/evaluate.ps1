# 在本机服务上登录。临时令牌仅传给测评子进程，结束后撤销本次会话。
[CmdletBinding()]
param(
    [ValidateRange(1, 65535)][int]$Port = 8083,
    [System.Management.Automation.PSCredential]$Credential,
    [string]$WorkspaceId,
    [switch]$Base,
    [switch]$Answers,
    [switch]$Check
)

$ErrorActionPreference = 'Stop'
if (-not $Credential) {
    $email = Read-Host 'TinyRag admin email'
    $password = Read-Host 'TinyRag password' -AsSecureString
    $Credential = [System.Management.Automation.PSCredential]::new($email, $password)
}
$origin = "http://127.0.0.1:$Port"
$oldToken = $env:TINYRAG_EVAL_TOKEN
$oldUrl = $env:TINYRAG_EVAL_URL
$oldWorkspace = $env:TINYRAG_EVAL_WORKSPACE
$session = $null
try {
    $payload = @{
        email = $Credential.UserName
        password = $Credential.GetNetworkCredential().Password
    } | ConvertTo-Json -Compress
    $session = Invoke-RestMethod -Method Post -Uri "$origin/api/auth/login" -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($payload)) -MaximumRedirection 0
    $env:TINYRAG_EVAL_TOKEN = $session.token
    $env:TINYRAG_EVAL_URL = $origin
    $env:TINYRAG_EVAL_WORKSPACE = $WorkspaceId
    $options = @()
    if ($Base) { $options += '--base' }
    if ($Answers) { $options += '--answers' }
    if ($Check) { $options += '--check' }
    & node (Join-Path $PSScriptRoot 'evaluate.mjs') @options
    if ($LASTEXITCODE -ne 0) { throw 'TinyRag evaluation failed.' }
} finally {
    $payload = $null
    $env:TINYRAG_EVAL_TOKEN = $oldToken
    $env:TINYRAG_EVAL_URL = $oldUrl
    $env:TINYRAG_EVAL_WORKSPACE = $oldWorkspace
    if ($session.token) {
        $headers = @{ Authorization = 'Bearer ' + $session.token }
        Invoke-RestMethod -Method Post -Uri "$origin/api/auth/logout" -Headers $headers -MaximumRedirection 0 | Out-Null
    }
}
