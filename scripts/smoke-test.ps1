param(
    [string]$BaseUrl = "http://localhost:8080",
    [int]$BurstCount = 12
)

$ErrorActionPreference = "Stop"
$BaseUrl = $BaseUrl.TrimEnd("/")

function Write-Check {
    param(
        [string]$Name,
        [bool]$Passed,
        [string]$Detail = ""
    )
    $status = if ($Passed) { "PASS" } else { "FAIL" }
    $color = if ($Passed) { "Green" } else { "Red" }
    Write-Host ("[{0}] {1}" -f $status, $Name) -ForegroundColor $color -NoNewline
    if ($Detail) {
        Write-Host (" - {0}" -f $Detail)
    } else {
        Write-Host ""
    }
    if (-not $Passed) {
        throw "Smoke test failed: $Name ($Detail)"
    }
}

function Invoke-HttpCapture {
    param(
        [string]$Method,
        [string]$Uri,
        [hashtable]$Headers = @{},
        [string]$Body = $null
    )
    $params = @{
        Method          = $Method
        Uri             = $Uri
        Headers         = $Headers
        UseBasicParsing = $true
        TimeoutSec      = 10
    }
    if ($null -ne $Body) {
        $params.ContentType = "application/json"
        $params.Body = $Body
    }

    try {
        $resp = Invoke-WebRequest @params
        return [pscustomobject]@{
            StatusCode = [int]$resp.StatusCode
            Headers    = $resp.Headers
            Content    = $resp.Content
        }
    } catch {
        $response = $_.Exception.Response
        if ($null -eq $response) {
            throw
        }
        $statusCode = [int]$response.StatusCode
        $content = ""
        if ($null -ne $response.GetResponseStream) {
            $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
            $content = $reader.ReadToEnd()
            $reader.Dispose()
        } elseif ($_.ErrorDetails -and $_.ErrorDetails.Message) {
            $content = $_.ErrorDetails.Message
        }
        return [pscustomobject]@{
            StatusCode = $statusCode
            Headers    = $response.Headers
            Content    = $content
        }
    }
}

function Get-HeaderValue {
    param(
        $Headers,
        [string]$Name
    )
    if ($null -eq $Headers) { return $null }
    foreach ($key in $Headers.Keys) {
        if ($key -ieq $Name) {
            $val = $Headers[$key]
            if ($val -is [array]) { return ($val -join ",") }
            return [string]$val
        }
    }
    return $null
}

$runId = [guid]::NewGuid().ToString("N").Substring(0, 8)
$clientId = "smoke-client-$runId"
$idemKey = "smoke-evt-$runId"

Write-Host "Running smoke tests against $BaseUrl (clientId=$clientId)..." -ForegroundColor Cyan

# 1. Actuator health check
$health = Invoke-RestMethod -Method Get -Uri "$BaseUrl/actuator/health" -TimeoutSec 10
Write-Check -Name "GET /actuator/health" -Passed ($health.status -eq "UP") -Detail "status=$($health.status), db=$($health.components.db.status)"

# 2. Actuator metrics check
$metrics = Invoke-RestMethod -Method Get -Uri "$BaseUrl/actuator/metrics" -TimeoutSec 10
Write-Check -Name "GET /actuator/metrics" -Passed ($metrics.names.Count -gt 0) -Detail "$($metrics.names.Count) metrics available"

# 3. Create webhook subscription
$subBody = @{
    clientId        = $clientId
    name            = "Smoke Test Hook"
    targetUrl       = "http://127.0.0.1:9/smoke-webhook"
    secretKey       = "whsec_smoke_test_secret_1234"
    eventTypeFilter = "order.created"
    maxRetries      = 2
} | ConvertTo-Json

$subResp = Invoke-HttpCapture -Method Post -Uri "$BaseUrl/api/v1/subscriptions" -Body $subBody
Write-Check -Name "POST /api/v1/subscriptions -> 201" -Passed ($subResp.StatusCode -eq 201) -Detail "status=$($subResp.StatusCode)"
$subJson = $subResp.Content | ConvertFrom-Json
$subscriptionId = $subJson.id
Write-Check -Name "Subscription response omits secretKey" -Passed (-not ($subJson.PSObject.Properties.Name -contains "secretKey"))

# 4. Ingest event -> 202 Accepted + HMAC signature + rate limit headers
$eventBody = @{
    subscriptionId = $subscriptionId
    eventType      = "order.created"
    payload        = @{ orderId = "ORD-$runId"; total = 49.99 }
} | ConvertTo-Json -Depth 5

$eventHeaders = @{
    "X-Client-Id"     = $clientId
    "Idempotency-Key" = $idemKey
}
$ingestResp = Invoke-HttpCapture -Method Post -Uri "$BaseUrl/api/v1/events" -Headers $eventHeaders -Body $eventBody
$sigHeader = Get-HeaderValue -Headers $ingestResp.Headers -Name "X-Webhook-Signature"
$limitHeader = Get-HeaderValue -Headers $ingestResp.Headers -Name "X-RateLimit-Limit"
$remHeader = Get-HeaderValue -Headers $ingestResp.Headers -Name "X-RateLimit-Remaining"
Write-Check -Name "POST /api/v1/events -> 202" -Passed ($ingestResp.StatusCode -eq 202) -Detail "limit=$limitHeader, remaining=$remHeader, sig=$sigHeader"
Write-Check -Name "X-Webhook-Signature format" -Passed ($sigHeader -like "sha256=*") -Detail $sigHeader
$eventId = ($ingestResp.Content | ConvertFrom-Json).eventId

# 5. Duplicate Idempotency-Key -> 409 Conflict
$dupResp = Invoke-HttpCapture -Method Post -Uri "$BaseUrl/api/v1/events" -Headers $eventHeaders -Body $eventBody
Write-Check -Name "Duplicate Idempotency-Key -> 409" -Passed ($dupResp.StatusCode -eq 409) -Detail "status=$($dupResp.StatusCode)"

# 6. Inspect event status
$statusResp = Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/events/$eventId" -TimeoutSec 10
Write-Check -Name "GET /api/v1/events/{id}" -Passed ($statusResp.eventId -eq $eventId) -Detail "status=$($statusResp.status), attempts=$($statusResp.attemptCount)"

# 7. Burst until 429 Too Many Requests with Retry-After header
$got429 = $false
$retryAfter = $null
for ($i = 1; $i -le $BurstCount; $i++) {
    $burstHeaders = @{
        "X-Client-Id"     = $clientId
        "Idempotency-Key" = "smoke-burst-$runId-$i"
    }
    $burstResp = Invoke-HttpCapture -Method Post -Uri "$BaseUrl/api/v1/events" -Headers $burstHeaders -Body $eventBody
    if ($burstResp.StatusCode -eq 429) {
        $got429 = $true
        $retryAfter = Get-HeaderValue -Headers $burstResp.Headers -Name "Retry-After"
        break
    }
}
Write-Check -Name "Rate limit triggers 429 Too Many Requests" -Passed $got429 -Detail "Retry-After=$retryAfter"
Write-Check -Name "429 includes Retry-After header" -Passed (-not [string]::IsNullOrWhiteSpace($retryAfter)) -Detail "Retry-After=$retryAfter"

# 8. Query DLQ listing endpoint
$dlqResp = Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/dlq" -TimeoutSec 10
Write-Check -Name "GET /api/v1/dlq" -Passed ($null -ne $dlqResp.content) -Detail "totalElements=$($dlqResp.totalElements)"

Write-Host "`nAll smoke tests passed!" -ForegroundColor Green
