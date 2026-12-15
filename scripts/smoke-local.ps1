param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$SpringProfile = "dev",
    [string]$DatabaseUrl = "",
    [switch]$UseRunningServer
)

$ErrorActionPreference = "Stop"
$base = $BaseUrl.TrimEnd('/')
$port = ([uri]$base).Port
$rootDir = Split-Path -Parent $PSScriptRoot
$jarPath = Join-Path $rootDir "backend\target\merqo-backend-0.0.1-SNAPSHOT.jar"
$proc = $null
$outLog = [System.IO.Path]::GetTempFileName()
$errLog = [System.IO.Path]::GetTempFileName()
$passed = 0

function Assert-Step($label, [bool]$ok, $detail = "") {
    if (-not $ok) {
        throw "[FAIL] $label $detail"
    }
    $script:passed++
    Write-Host ("[PASS] {0} {1}" -f $label, $detail) -ForegroundColor Green
}

function Invoke-ApiJson {
    param(
        [string]$Method,
        [string]$Url,
        [Microsoft.PowerShell.Commands.WebRequestSession]$Session = $null,
        [hashtable]$Headers = @{},
        [string]$Body = $null
    )
    $reqHeaders = @{}
    foreach ($k in $Headers.Keys) { $reqHeaders[$k] = $Headers[$k] }
    $params = @{
        Uri             = $Url
        Method          = $Method
        Headers         = $reqHeaders
        UseBasicParsing = $true
    }
    if ($Session) {
        $params.WebSession = $Session
        $csrfCookie = $Session.Cookies.GetCookies([uri]$base) | Where-Object { $_.Name -eq "XSRF-TOKEN" } | Select-Object -First 1
        if ($csrfCookie -and -not $reqHeaders.ContainsKey("X-XSRF-TOKEN")) {
            $reqHeaders["X-XSRF-TOKEN"] = $csrfCookie.Value
        }
    }
    if ($Body) {
        $params.ContentType = "application/json"
        $params.Body = $Body
    }
    try {
        $resp = Invoke-WebRequest @params
        $json = if ($resp.Content) { $resp.Content | ConvertFrom-Json } else { $null }
        return [pscustomobject]@{ Status = [int]$resp.StatusCode; Body = $json; Raw = $resp.Content }
    } catch {
        $r = $_.Exception.Response
        if (-not $r) { throw }
        $reader = New-Object System.IO.StreamReader($r.GetResponseStream())
        $raw = $reader.ReadToEnd()
        $json = try { $raw | ConvertFrom-Json } catch { $null }
        return [pscustomobject]@{ Status = [int]$r.StatusCode; Body = $json; Raw = $raw }
    }
}

function Sign-IntegrationHeaders([string]$KeyId, [string]$Secret, [string]$Body) {
    $ts = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds().ToString()
    $hmac = New-Object System.Security.Cryptography.HMACSHA256
    $hmac.Key = [System.Text.Encoding]::UTF8.GetBytes($Secret)
    $hash = $hmac.ComputeHash([System.Text.Encoding]::UTF8.GetBytes("$ts.$Body"))
    $sig = ([System.BitConverter]::ToString($hash)).Replace("-", "").ToLowerInvariant()
    return @{
        "X-Merqo-Key"       = $KeyId
        "X-Merqo-Timestamp" = $ts
        "X-Merqo-Signature" = $sig
    }
}

try {
    if (-not $UseRunningServer) {
        if (-not (Test-Path $jarPath)) {
            throw "Packaged JAR not found at $jarPath. Run scripts\run-tests.bat first."
        }
        $javaBin = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\java.exe" } else { "java" }
        $env:SPRING_PROFILES_ACTIVE = $SpringProfile
        $env:SERVER_PORT = "$port"
        $env:DEMO_MODE = "true"
        $env:WEBSITE_MODE = "mock"
        $env:PAYMENT_MODE = "mock"
        $env:COURIER_MODE = "mock"
        if ($DatabaseUrl) {
            $env:DATABASE_URL = $DatabaseUrl
        }
        $proc = Start-Process -FilePath $javaBin -ArgumentList @("-jar", $jarPath) -WorkingDirectory $rootDir -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru -NoNewWindow

        $ready = $false
        $bootDeadline = (Get-Date).AddSeconds(120)
        while ((Get-Date) -lt $bootDeadline) {
            Start-Sleep -Seconds 1
            if ($proc.HasExited) {
                $outText = (Get-Content $outLog -Tail 30 -ErrorAction SilentlyContinue) -join "`n"
                $errText = (Get-Content $errLog -Tail 30 -ErrorAction SilentlyContinue) -join "`n"
                throw "Backend exited prematurely ($($proc.ExitCode)):`n$outText`n$errText"
            }
            try {
                $ping = Invoke-WebRequest -Uri "$base/api/v1/health/ping" -UseBasicParsing -TimeoutSec 2
                if ($ping.StatusCode -eq 200) {
                    $ready = $true
                    break
                }
            } catch {
                # Still booting
            }
        }
        Assert-Step "Local backend health ping" $ready "($base/api/v1/health/ping)"
    } else {
        $ping = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/health/ping"
        Assert-Step "Running backend health ping" ($ping.Status -eq 200)
    }

    # Wait up to 120s for demo seeders to finish so we do not race startup seeding.
    $seedDeadline = (Get-Date).AddSeconds(120)
    $seedReady = $false
    $lastSeedReason = "Demo seeders did not finish within 120s"
    while ((Get-Date) -lt $seedDeadline) {
        if ($proc -and $proc.HasExited) {
            $outText = (Get-Content $outLog -Tail 30 -ErrorAction SilentlyContinue) -join "`n"
            $errText = (Get-Content $errLog -Tail 30 -ErrorAction SilentlyContinue) -join "`n"
            throw "Backend exited while waiting for demo seed ($($proc.ExitCode)):`n$outText`n$errText"
        }
        $probeSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
        try {
            $st = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $probeSession
            if ($st.Status -ne 200) {
                $lastSeedReason = "GET /api/v1/auth/status returned HTTP $($st.Status)"
            } elseif (-not $st.Body.demoMode) {
                $lastSeedReason = "GET /api/v1/auth/status reported demoMode=false (DEMO_MODE must be true)"
                break
            } elseif ($st.Body.setupRequired) {
                $lastSeedReason = "GET /api/v1/auth/status still reports setupRequired=true (owner account not seeded yet)"
            } else {
                $accts = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/demo/accounts" -Session $probeSession
                $hasOwnerAcct = ($accts.Status -eq 200) -and (@($accts.Body | Where-Object { $_.accountKey -eq "owner" }).Count -ge 1)
                if (-not $hasOwnerAcct) {
                    $lastSeedReason = "GET /api/v1/demo/accounts did not return seeded demo accounts"
                } else {
                    $lg = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/login" -Session $probeSession -Body '{"accountKey":"owner"}'
                    if ($lg.Status -ne 200 -or $lg.Body.accountType -ne "OWNER") {
                        $lastSeedReason = "Demo owner login not ready yet (HTTP $($lg.Status))"
                    } else {
                        $shp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/shipments?page=0&size=1" -Session $probeSession
                        $sups = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/suppliers" -Session $probeSession
                        $logDone = $true
                        if (-not $UseRunningServer -and $outLog -and (Test-Path $outLog)) {
                            $logText = Get-Content $outLog -Raw -ErrorAction SilentlyContinue
                            $logDone = [bool]($logText -and $logText.Contains("The demo data is ready"))
                        }
                        if ($shp.Status -eq 200 -and [int]$shp.Body.totalItems -ge 1 -and $sups.Status -eq 200 -and @($sups.Body).Count -ge 1 -and $logDone) {
                            $lastSeedReason = "owner and demo data ready"
                            $seedReady = $true
                            break
                        }
                        $lastSeedReason = "Demo data seed incomplete (shipments=$($shp.Status), totalItems=$($shp.Body.totalItems), suppliers=$($sups.Status))"
                    }
                }
            }
        } catch {
            $lastSeedReason = "Seed readiness probe error: $($_.Exception.Message)"
        }
        Start-Sleep -Seconds 1
    }
    Assert-Step "Demo seed readiness (within 120s)" $seedReady "($lastSeedReason)"

    # 1. Owner login
    $ownerSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $ownerSession
    $ownerLogin = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/login" -Session $ownerSession -Body '{"accountKey":"owner"}'
    Assert-Step "Owner demo login" ($ownerLogin.Status -eq 200 -and $ownerLogin.Body.accountType -eq "OWNER")

    # 2. Demo simulator info & Integration key creation (secret shown once)
    $simInfo = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/demo/simulator-info" -Session $ownerSession
    Assert-Step "Simulator info" ($simInfo.Status -eq 200 -and $simInfo.Body.demoClient.keyId -eq "mk_demo_webshop")

    $smokeName = "Smoke Store " + ([guid]::NewGuid().ToString().Substring(0, 6))
    $createdKey = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/integration/clients" -Session $ownerSession -Body (@{ name = $smokeName } | ConvertTo-Json -Compress)
    Assert-Step "Create integration key" ($createdKey.Status -eq 201 -and $createdKey.Body.secret.StartsWith("ms_"))
    $keyId = $createdKey.Body.client.keyId
    $secret = $createdKey.Body.secret

    $listKeys = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/integration/clients" -Session $ownerSession
    Assert-Step "Client list redacts secrets" ($listKeys.Status -eq 200 -and -not $listKeys.Raw.Contains($secret))

    # 3. Signed stock check
    $stockHeaders = Sign-IntegrationHeaders $keyId $secret ""
    $stockResp = Invoke-ApiJson -Method "Get" -Url "$base/integration/v1/stock?sku=TE-100-BLK" -Headers $stockHeaders
    Assert-Step "Signed integration stock query" ($stockResp.Status -eq 200 -and $stockResp.Body.items[0].found -eq $true)
    $availBefore = [int]$stockResp.Body.items[0].available

    # 4. Signed order webhook + idempotent replay
    $extId = "SMK-" + ([guid]::NewGuid().ToString().Substring(0, 8))
    $orderPayload = @{
        externalOrderId = $extId
        customerName    = "Smoke Test Buyer"
        phone           = "+880 1711-223344"
        address         = "Road 7, Dhanmondi, Dhaka"
        district        = "Dhaka"
        lines           = @(@{ sku = "TE-100-BLK"; quantity = 1; unitPrice = "750.00" })
        shippingFee     = "60.00"
        discountTotal   = "0.00"
        total           = "810.00"
        paymentMode     = "COD"
        advanceAmount   = "0.00"
        codAmount       = "810.00"
    } | ConvertTo-Json -Depth 5 -Compress

    $h1 = Sign-IntegrationHeaders $keyId $secret $orderPayload
    $post1 = Invoke-ApiJson -Method "Post" -Url "$base/integration/v1/orders" -Headers $h1 -Body $orderPayload
    Assert-Step "Signed website order intake (201)" ($post1.Status -eq 201 -and $post1.Body.status -eq "PENDING_CONFIRMATION")
    $orderId = $post1.Body.orderId

    $h2 = Sign-IntegrationHeaders $keyId $secret $orderPayload
    $post2 = Invoke-ApiJson -Method "Post" -Url "$base/integration/v1/orders" -Headers $h2 -Body $orderPayload
    Assert-Step "Idempotent replay returns 200" ($post2.Status -eq 200 -and $post2.Body.idempotentReplay -eq $true -and $post2.Body.orderId -eq $orderId)

    # 5. Staff call, confirm, availability check & owner cancel
    $ordersSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $ordersSession
    $ordersLogin = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/login" -Session $ordersSession -Body '{"accountKey":"orders"}'
    Assert-Step "Orders staff login" ($ordersLogin.Status -eq 200)

    $callResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$orderId/calls" -Session $ordersSession -Body '{"result":"ANSWERED","note":"Confirmed address"}'
    Assert-Step "Staff log confirmation call" ($callResp.Status -eq 200 -and $callResp.Body.callLogs.Count -eq 1)

    $confirmResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$orderId/confirm" -Session $ordersSession -Body '{}'
    Assert-Step "Staff confirm reserves stock" ($confirmResp.Status -eq 200 -and $confirmResp.Body.status -eq "CONFIRMED")

    $stockAfterHeaders = Sign-IntegrationHeaders $keyId $secret ""
    $stockAfter = Invoke-ApiJson -Method "Get" -Url "$base/integration/v1/stock?sku=TE-100-BLK" -Headers $stockAfterHeaders
    Assert-Step "Available stock dropped by 1 after confirm" ([int]$stockAfter.Body.items[0].available -eq ($availBefore - 1))

    # 6. Manual order & customer risk lookup
    $histResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/customers/history?phone=01911100003" -Session $ordersSession
    Assert-Step "Customer HIGH refusal risk badge" ($histResp.Status -eq 200 -and $histResp.Body.riskTier -eq "HIGH")

    $manualPayload = @{
        customerName  = "Manual Smoke Buyer"
        phone         = "01712345678"
        address       = "Banani Road 11"
        district      = "Dhaka"
        lines         = @(@{ sku = "TE-100-BLK"; quantity = 1 })
        shippingFee   = "60.00"
        discountTotal = "0.00"
        paymentMode   = "COD"
        confirmNow    = $false
    } | ConvertTo-Json -Depth 4 -Compress
    $manualResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/manual" -Session $ordersSession -Body $manualPayload
    Assert-Step "Create manual order (201)" ($manualResp.Status -eq 201 -and $manualResp.Body.channel -eq "MANUAL")

    # 7. Cancel confirmed order as owner & verify release
    $cancelResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$orderId/cancel" -Session $ownerSession -Body '{"reason":"CUSTOMER_REQUESTED"}'
    Assert-Step "Cancel confirmed order releases reservation" ($cancelResp.Status -eq 200 -and $cancelResp.Body.releasedReservation -eq $true)

    # 8. Test zero-dependency Node website simulator against running server
    $nodeOut = node (Join-Path $rootDir "tools\website-simulator\send-order.mjs") --url $base --sku TE-100-BLK --price 750.00 --replay
    Assert-Step "Node website simulator + replay" ($LASTEXITCODE -eq 0 -and ($nodeOut -join "`n").Contains("PENDING_CONFIRMATION"))

    # 9. Disable test client
    $disResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/integration/clients/$($createdKey.Body.client.id)/disable" -Session $ownerSession
    Assert-Step "Disable smoke integration key" ($disResp.Status -eq 200 -and $disResp.Body.active -eq $false)

    # 10. Phase 5: Simulate provider payment, record advance, check with mock provider, cancel, refund lifecycle
    $prepaidPayload = @{
        customerName  = "Prepaid Smoke Buyer"
        phone         = "01712345679"
        address       = "Uttara Sector 10"
        district      = "Dhaka"
        lines         = @(@{ sku = "TE-100-BLK"; quantity = 1 })
        shippingFee   = "60.00"
        discountTotal = "0.00"
        paymentMode   = "FULL_PREPAID"
        advanceAmount = "810.00"
        confirmNow    = $true
    } | ConvertTo-Json -Depth 4 -Compress
    $prepaidOrder = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/manual" -Session $ownerSession -Body $prepaidPayload
    Assert-Step "Create prepaid manual order for payment smoke" ($prepaidOrder.Status -eq 201 -and $prepaidOrder.Body.readyForShipment -eq $false) "($($prepaidOrder.Status))"
    $prepaidId = $prepaidOrder.Body.id
    $prepaidTotal = [string]$prepaidOrder.Body.total

    $simTrx = "SMKBK" + ([guid]::NewGuid().ToString("N").Substring(0, 6).ToUpperInvariant())
    $simPayBody = @{
        method     = "BKASH"
        reference  = $simTrx
        amount     = $prepaidTotal
        senderHint = "01700000001"
        variant    = "MATCH"
    } | ConvertTo-Json -Compress
    $simPay = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/simulate-payment" -Session $ownerSession -Body $simPayBody
    Assert-Step "Seed mock provider transaction" ($simPay.Status -eq 201) "($($simPay.Status))"

    $recPayBody = @{
        method    = "BKASH"
        amount    = $prepaidTotal
        reference = $simTrx
        payerNote = "Smoke prepaid transfer"
    } | ConvertTo-Json -Compress
    $recPay = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$prepaidId/payments" -Session $ownerSession -Body $recPayBody
    Assert-Step "Record order payment (PENDING_VERIFICATION)" ($recPay.Status -eq 201 -and $recPay.Body.status -eq "PENDING_VERIFICATION") "($($recPay.Status))"
    $payId = $recPay.Body.id

    $chkPay = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/payments/$payId/check" -Session $ownerSession -Body '{}'
    Assert-Step "Mock provider verifies payment" ($chkPay.Status -eq 200 -and $chkPay.Body.outcome -eq "CONFIRMED" -and $chkPay.Body.payment.status -eq "VERIFIED") "($($chkPay.Status))"

    $afterPrepayOrder = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/$prepaidId" -Session $ownerSession
    Assert-Step "Confirmed prepaid order becomes readyForShipment" ($afterPrepayOrder.Status -eq 200 -and $afterPrepayOrder.Body.readyForShipment -eq $true)

    $cancelPrepaid = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$prepaidId/cancel" -Session $ownerSession -Body '{"reason":"CUSTOMER_REQUESTED"}'
    Assert-Step "Cancel verified prepaid order" ($cancelPrepaid.Status -eq 200)

    $reqRefund = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$prepaidId/refunds" -Session $ownerSession -Body (@{ amount = $prepaidTotal; reason = "ORDER_CANCELLED"; note = "Smoke cancel refund" } | ConvertTo-Json -Compress)
    Assert-Step "Request refund" ($reqRefund.Status -eq 201 -and $reqRefund.Body.status -eq "REQUESTED") "($($reqRefund.Status))"
    $refundId = $reqRefund.Body.id

    $appRefund = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/refunds/$refundId/approve" -Session $ownerSession -Body '{"note":"Owner approved smoke refund"}'
    Assert-Step "Approve refund" ($appRefund.Status -eq 200 -and $appRefund.Body.status -eq "APPROVED")

    $payRefund = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/refunds/$refundId/pay" -Session $ownerSession -Body '{"payoutMethod":"CASH","note":"Cash payout smoke"}'
    Assert-Step "Pay refund (PAID)" ($payRefund.Status -eq 200 -and $payRefund.Body.status -eq "PAID")

    # 11. Phase 5: COD collection + exact settlement + Payments history & summary
    $codOrderPayload = @{
        customerName  = "COD Smoke Buyer"
        phone         = "01812345680"
        address       = "Mirpur DOHS"
        district      = "Dhaka"
        lines         = @(@{ sku = "TE-100-BLK"; quantity = 1 })
        shippingFee   = "60.00"
        discountTotal = "0.00"
        paymentMode   = "COD"
        confirmNow    = $true
    } | ConvertTo-Json -Depth 4 -Compress
    $codOrder = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/manual" -Session $ownerSession -Body $codOrderPayload
    Assert-Step "Create confirmed COD order for settlement smoke" ($codOrder.Status -eq 201)
    $codOrderId = $codOrder.Body.id
    $codGross = [decimal]$codOrder.Body.codAmount
    $codFee = [decimal]20.00
    $codNet = ($codGross - $codFee).ToString("0.00", [System.Globalization.CultureInfo]::InvariantCulture)
    $codGrossStr = $codGross.ToString("0.00", [System.Globalization.CultureInfo]::InvariantCulture)

    $codColBody = @{
        courier     = "STEADFAST"
        amount      = $codGrossStr
        collectedOn = (Get-Date -Format "yyyy-MM-dd")
        note        = "Smoke COD collection"
    } | ConvertTo-Json -Compress
    $codCol = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$codOrderId/cod-collections" -Session $ownerSession -Body $codColBody
    Assert-Step "Record COD collection" ($codCol.Status -eq 201) "($($codCol.Status))"

    $setRef = "STF-SMK-" + ([guid]::NewGuid().ToString("N").Substring(0, 6).ToUpperInvariant())
    $settleBody = @{
        courier        = "STEADFAST"
        reference      = $setRef
        receivedOn     = (Get-Date -Format "yyyy-MM-dd")
        receiveMethod  = "BANK"
        amountReceived = $codNet
        lines          = @(@{ orderId = $codOrderId; codCollectedAmount = $codGrossStr; fee = "20.00" })
    } | ConvertTo-Json -Depth 4 -Compress
    $settleResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/cod/settlements" -Session $ownerSession -Body $settleBody
    Assert-Step "Create exact courier settlement (NONE)" ($settleResp.Status -eq 201 -and $settleResp.Body.differenceKind -eq "NONE")

    $payHist = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/payments/history?page=0&size=10" -Session $ownerSession
    $paySum = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/payments/summary" -Session $ownerSession
    Assert-Step "Payments history & summary align" ($payHist.Status -eq 200 -and $paySum.Status -eq 200 -and $payHist.Body.totalItems -eq $paySum.Body.totalCount)

    # 12. Phase 6: Steadfast + Pathao mock shipping, tracking, auto-COD, settlement suggest, and return to origin
    $sfOrderPayload = @{
        customerName  = "Steadfast Smoke Buyer"
        phone         = "01744000001"
        address       = "Zindabazar Main Road, Sylhet"
        district      = "Sylhet"
        lines         = @(@{ sku = "TE-100-BLK"; quantity = 1 })
        shippingFee   = "60.00"
        discountTotal = "0.00"
        paymentMode   = "COD"
        confirmNow    = $true
    } | ConvertTo-Json -Depth 4 -Compress
    $sfOrd = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/manual" -Session $ownerSession -Body $sfOrderPayload
    Assert-Step "Create confirmed order for Steadfast smoke" ($sfOrd.Status -eq 201)
    $sfOrdId = $sfOrd.Body.id
    $sfReady = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$sfOrdId/ready" -Session $ownerSession -Body '{}'
    Assert-Step "Mark Steadfast order READY_TO_SHIP" ($sfReady.Status -eq 200 -and $sfReady.Body -eq "READY_TO_SHIP")
    $sfPrefill = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/$sfOrdId/shipping/prefill?courier=STEADFAST" -Session $ownerSession
    Assert-Step "Steadfast prefill returns server COD and empty locations" ($sfPrefill.Status -eq 200 -and $sfPrefill.Body.courier -eq "STEADFAST" -and $sfPrefill.Body.cities.Count -eq 0 -and $sfPrefill.Body.codAmountIsServerSet -eq $true)
    $sfBook = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$sfOrdId/shipments" -Session $ownerSession -Body (@{
        courier = "STEADFAST"
        recipientName = "Steadfast Smoke Buyer"
        recipientPhone = "01744000001"
        recipientAddress = "Zindabazar Main Road, Sylhet"
        idempotencyKey = "smk-sf-" + ([guid]::NewGuid().ToString("N").Substring(0, 8))
    } | ConvertTo-Json -Compress)
    Assert-Step "Book Steadfast mock parcel (201)" ($sfBook.Status -eq 201 -and $sfBook.Body.courier -eq "STEADFAST")
    $sfShpId = $sfBook.Body.shipmentId
    $sfCid = $sfBook.Body.consignmentId

    $ptOrderPayload = @{
        customerName  = "Pathao Smoke Buyer"
        phone         = "01744000002"
        address       = "Road 27, Dhanmondi, Dhaka"
        district      = "Dhaka"
        lines         = @(@{ sku = "TE-100-BLK"; quantity = 1 })
        shippingFee   = "60.00"
        discountTotal = "0.00"
        paymentMode   = "ADVANCE_COD"
        advanceAmount = "300.00"
        confirmNow    = $true
    } | ConvertTo-Json -Depth 4 -Compress
    $ptOrd = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/manual" -Session $ownerSession -Body $ptOrderPayload
    Assert-Step "Create ADVANCE_COD order for Pathao smoke" ($ptOrd.Status -eq 201)
    $ptOrdId = $ptOrd.Body.id
    $ptLineId = $ptOrd.Body.lines[0].id
    $ptPayTrx = "SMKPT" + ([guid]::NewGuid().ToString("N").Substring(0, 6).ToUpperInvariant())
    $ptRecPay = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$ptOrdId/payments" -Session $ownerSession -Body (@{ method = "BKASH"; amount = "300.00"; reference = $ptPayTrx } | ConvertTo-Json -Compress)
    Assert-Step "Record Pathao order advance payment" ($ptRecPay.Status -eq 201)
    $ptVerPay = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/payments/$($ptRecPay.Body.id)/verify" -Session $ownerSession -Body '{"decision":"VERIFIED","confirmedAmount":"300.00","evidence":"Smoke verified"}'
    Assert-Step "Verify Pathao advance payment" ($ptVerPay.Status -eq 200)
    $ptReady = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$ptOrdId/ready" -Session $ownerSession -Body '{}'
    Assert-Step "Mark Pathao order READY_TO_SHIP" ($ptReady.Status -eq 200 -and $ptReady.Body -eq "READY_TO_SHIP")
    $ptPrefill = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/$ptOrdId/shipping/prefill?courier=PATHAO" -Session $ownerSession
    Assert-Step "Pathao prefill includes city/zone candidates" ($ptPrefill.Status -eq 200 -and $ptPrefill.Body.cities.Count -ge 1)
    $ptBook = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$ptOrdId/shipments" -Session $ownerSession -Body (@{
        courier = "PATHAO"
        recipientName = "Pathao Smoke Buyer"
        recipientPhone = "01744000002"
        recipientAddress = "Road 27, Dhanmondi, Dhaka"
        cityId = "1"
        zoneId = "298"
        idempotencyKey = "smk-pt-" + ([guid]::NewGuid().ToString("N").Substring(0, 8))
    } | ConvertTo-Json -Compress)
    Assert-Step "Book Pathao mock parcel (201)" ($ptBook.Status -eq 201 -and $ptBook.Body.courier -eq "PATHAO")
    $ptShpId = $ptBook.Body.shipmentId
    $ptCid = $ptBook.Body.consignmentId

    # Simulate Picked on both parcels & refresh -> both move orders to SHIPPED
    $simSfPick = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/simulate-courier-status" -Session $ownerSession -Body (@{ consignmentId = $sfCid; rawStatus = "Picked" } | ConvertTo-Json -Compress)
    $simPtPick = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/simulate-courier-status" -Session $ownerSession -Body (@{ consignmentId = $ptCid; rawStatus = "Picked" } | ConvertTo-Json -Compress)
    Assert-Step "Simulate Picked status in mock courier" ($simSfPick.Status -eq 200 -and $simPtPick.Status -eq 200)
    $refSfPick = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/shipments/$sfShpId/refresh" -Session $ownerSession -Body '{}'
    $refPtPick = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/shipments/$ptShpId/refresh" -Session $ownerSession -Body '{}'
    Assert-Step "Refresh moves both parcels to PICKED_UP" ($refSfPick.Status -eq 200 -and $refSfPick.Body.status -eq "PICKED_UP" -and $refPtPick.Body.status -eq "PICKED_UP")

    $sfOrdShipped = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/$sfOrdId" -Session $ownerSession
    Assert-Step "Steadfast order transitioned to SHIPPED" ($sfOrdShipped.Body.status -eq "SHIPPED")

    Write-Host "Waiting 31s for per-shipment refresh cooldown..."
    Start-Sleep -Seconds 31

    $simSfDel = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/simulate-courier-status" -Session $ownerSession -Body (@{ consignmentId = $sfCid; rawStatus = "Delivered"; collectedAmount = $sfBook.Body.codAmount } | ConvertTo-Json -Compress)
    $simPtRet = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/simulate-courier-status" -Session $ownerSession -Body (@{ consignmentId = $ptCid; rawStatus = "Returning" } | ConvertTo-Json -Compress)
    Assert-Step "Simulate Delivered (Steadfast) & Returning (Pathao)" ($simSfDel.Status -eq 200 -and $simPtRet.Status -eq 200)
    $refSfDel = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/shipments/$sfShpId/refresh" -Session $ownerSession -Body '{}'
    $refPtRet = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/shipments/$ptShpId/refresh" -Session $ownerSession -Body '{}'
    Assert-Step "Refresh applies DELIVERED and RETURNING" ($refSfDel.Status -eq 200 -and $refSfDel.Body.status -eq "DELIVERED" -and $refPtRet.Body.status -eq "RETURNING")

    $sfSuggest = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/cod/settlements/suggest?courier=STEADFAST" -Session $ownerSession
    $hasSfSuggested = $sfSuggest.Status -eq 200 -and (@($sfSuggest.Body | Where-Object { $_.orderId -eq $sfOrdId }).Count -eq 1)
    Assert-Step "Auto-COD collection surfaces in settlement suggestions" $hasSfSuggested

    $recvPt = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/shipments/$ptShpId/receive-return" -Session $ownerSession -Body (@{ lines = @(@{ orderLineId = $ptLineId; quantity = 1 }); note = "Smoke return receipt" } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Receive Pathao return to inspection completes return" ($recvPt.Status -eq 200 -and $recvPt.Body.complete -eq $true)
    $ptOrdReturned = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/$ptOrdId" -Session $ownerSession
    Assert-Step "Returned order moves to RETURNED with refundDue=true" ($ptOrdReturned.Body.status -eq "RETURNED" -and $ptOrdReturned.Body.paymentPosition.refundDue -eq $true)

    $shipSum = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/shipping/summary" -Session $ownerSession
    $shipExc = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/shipping/exceptions" -Session $ownerSession
    Assert-Step "Shipping summary & exceptions endpoints return 200" ($shipSum.Status -eq 200 -and $shipExc.Status -eq 200)

    # 13. Phase 7: Suppliers, PO lifecycle, WhatsApp message, partial & higher-price receive, ledger, search, history, restock suggestions & quick purchase
    $smkSuffix = ([guid]::NewGuid().ToString("N").Substring(0, 6).ToUpperInvariant())
    $sup1Name = "Smoke Knitwear $smkSuffix"
    $sup1Resp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/suppliers" -Session $ownerSession -Body (@{
        name             = $sup1Name
        businessName     = "$sup1Name Ltd"
        contactName      = "Karim Ahmed"
        phone            = "01711223344"
        paymentTermsDays = 30
    } | ConvertTo-Json -Compress)
    Assert-Step "Create first smoke supplier (201)" ($sup1Resp.Status -eq 201 -and $sup1Resp.Body.hasWhatsapp -eq $true)
    $sup1Id = $sup1Resp.Body.id

    $locsResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/locations" -Session $ownerSession
    $whLoc = @($locsResp.Body) | Where-Object { $_.code -eq "WH" } | Select-Object -First 1
    $dmLoc = @($locsResp.Body) | Where-Object { $_.code -eq "DM" } | Select-Object -First 1
    Assert-Step "Resolve WH and DM locations" ($null -ne $whLoc -and $null -ne $dmLoc)
    $whId = $whLoc.id
    $dmId = $dmLoc.id

    $teSearch = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/variants?q=TE-100-BLK&activeOnly=true&size=5" -Session $ownerSession
    $teVar = @($teSearch.Body.items) | Where-Object { $_.sku -eq "TE-100-BLK" } | Select-Object -First 1
    $qpSearch = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/variants?q=HD-200-M&activeOnly=true&size=5" -Session $ownerSession
    $qpVar = @($qpSearch.Body.items) | Where-Object { $_.sku -eq "HD-200-M" } | Select-Object -First 1
    $rstSearch = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/variants?q=TE-100-WHT&activeOnly=true&size=5" -Session $ownerSession
    $restockVar = @($rstSearch.Body.items) | Where-Object { $_.sku -eq "TE-100-WHT" } | Select-Object -First 1
    Assert-Step "Resolve catalog variants for smoke PO" ($null -ne $teVar -and $null -ne $restockVar)
    $teVarId = $teVar.id
    $teCostBefore = if ($null -ne $teVar.costPrice) { [decimal]$teVar.costPrice } else { [decimal]400.00 }
    $agreedCost = [decimal]::Round($teCostBefore + 10.00, 2)
    $higherCost = [decimal]::Round($teCostBefore + 55.00, 2)

    $whStockBeforeResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/inventory/stock?locationId=$whId&q=TE-100-BLK" -Session $ownerSession
    $whStockRowBefore = @($whStockBeforeResp.Body) | Where-Object { $_.variantId -eq $teVarId } | Select-Object -First 1
    $whOnHandBefore = if ($whStockRowBefore) { [int]$whStockRowBefore.onHand } else { 0 }

    $linkResp = Invoke-ApiJson -Method "Put" -Url "$base/api/v1/suppliers/$sup1Id/products/$teVarId" -Session $ownerSession -Body (@{
        supplierSku    = "SMK-TEE-$smkSuffix"
        agreedUnitCost = $agreedCost
        leadTimeDays   = 3
        preferred      = $false
    } | ConvertTo-Json -Compress)
    Assert-Step "Link variant TE-100-BLK to supplier with agreed price" ($linkResp.Status -eq 200 -and [decimal]$linkResp.Body.agreedUnitCost -eq $agreedCost)

    $poCreate = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/purchase-orders" -Session $ownerSession -Body (@{
        supplierId            = $sup1Id
        destinationLocationId = $whId
        note                  = "Smoke PO $smkSuffix"
        lines                 = @(@{ variantId = $teVarId; quantity = 5; unitCost = $agreedCost })
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Create draft purchase order (201)" ($poCreate.Status -eq 201 -and $poCreate.Body.status -eq "DRAFT")
    $poId = $poCreate.Body.id
    $poLineId = $poCreate.Body.lines[0].id

    $poApprove = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/purchase-orders/$poId/approve" -Session $ownerSession -Body '{}'
    Assert-Step "Approve purchase order" ($poApprove.Status -eq 200 -and $poApprove.Body.status -eq "APPROVED")

    $poMsg = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/purchase-orders/$poId/message?includePrices=true" -Session $ownerSession
    $waValid = ($poMsg.Status -eq 200) -and ($poMsg.Body.hasWhatsapp -eq $true) -and ($poMsg.Body.whatsappUrl -match '^https://wa\.me/8801711223344\?text=.+')
    Assert-Step "Fetch PO WhatsApp message link" $waValid

    $poSent = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/purchase-orders/$poId/mark-sent" -Session $ownerSession -Body '{"via":"WHATSAPP","note":"Sent smoke WhatsApp message"}'
    Assert-Step "Mark PO as SENT" ($poSent.Status -eq 200 -and $poSent.Body.status -eq "SENT")

    $rec1Key = "smk-rec1-$smkSuffix"
    $rec1 = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/purchase-orders/$poId/receipts" -Session $ownerSession -Headers @{ "Idempotency-Key" = $rec1Key } -Body (@{
        challanNumber = "CH-1-$smkSuffix"
        note          = "Partial smoke receipt"
        lines         = @(@{ poLineId = $poLineId; quantity = 2 })
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Receive partial PO delivery (2 of 5)" ($rec1.Status -eq 201 -and $rec1.Body.poStatus -eq "PARTIALLY_RECEIVED")

    $rec2Key = "smk-rec2-$smkSuffix"
    $rec2 = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/purchase-orders/$poId/receipts" -Session $ownerSession -Headers @{ "Idempotency-Key" = $rec2Key } -Body (@{
        challanNumber = "CH-2-$smkSuffix"
        note          = "Final smoke receipt"
        lines         = @(@{ poLineId = $poLineId; quantity = 3; unitCost = $higherCost; note = "Higher yarn cost on balance batch" })
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Receive remaining 3 units at higher cost with variance note" ($rec2.Status -eq 201 -and $rec2.Body.poStatus -eq "RECEIVED")

    $whStockAfterResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/inventory/stock?locationId=$whId&q=TE-100-BLK" -Session $ownerSession
    $whStockRowAfter = @($whStockAfterResp.Body) | Where-Object { $_.variantId -eq $teVarId } | Select-Object -First 1
    $teSearchAfter = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/variants?q=TE-100-BLK&size=5" -Session $ownerSession
    $teVarAfter = @($teSearchAfter.Body.items) | Where-Object { $_.sku -eq "TE-100-BLK" } | Select-Object -First 1
    Assert-Step "Verify WH stock +5 and variant current cost updated" (([int]$whStockRowAfter.onHand -eq ($whOnHandBefore + 5)) -and ([decimal]$teVarAfter.costPrice -eq $higherCost))

    $sup2Name = "Smoke Textiles $smkSuffix"
    $sup2Resp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/suppliers" -Session $ownerSession -Body (@{
        name             = $sup2Name
        contactName      = "Farhana Islam"
        phone            = "01811223355"
        paymentTermsDays = 15
    } | ConvertTo-Json -Compress)
    Assert-Step "Create second smoke supplier (201)" ($sup2Resp.Status -eq 201)
    $sup2Id = $sup2Resp.Body.id

    $openBal = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/suppliers/$sup2Id/opening-balance" -Session $ownerSession -Body '{"type":"OPENING_PAYABLE","amount":1200.00,"note":"Smoke opening payable"}'
    Assert-Step "Record opening balance on second supplier" ($openBal.Status -eq 201)

    $payKey = "smk-pay-$smkSuffix"
    $supPay = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/suppliers/$sup2Id/payments" -Session $ownerSession -Headers @{ "Idempotency-Key" = $payKey } -Body '{"method":"CASH","amount":450.00,"note":"Smoke partial cash payment"}'
    Assert-Step "Record supplier payment" ($supPay.Status -eq 201)

    $sup2Ledger = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/suppliers/$sup2Id/ledger" -Session $ownerSession
    $payablesResp = Invoke-ApiJson -Method "Get" -Url ("$base/api/v1/suppliers/payables?q=" + [uri]::EscapeDataString($sup2Name)) -Session $ownerSession
    $sup2PayRow = @($payablesResp.Body.suppliers) | Where-Object { $_.supplierId -eq $sup2Id } | Select-Object -First 1
    Assert-Step "Check derived ledger balance (750.00) and payables aging" ($sup2Ledger.Status -eq 200 -and [decimal]$sup2Ledger.Body.currentBalance -eq 750.00 -and $null -ne $sup2PayRow -and [decimal]$sup2PayRow.payable -eq 750.00)

    # Search by product code and name showing both our new supplier and a second supplier
    $searchCode = if ($teVar.productCode) { [string]$teVar.productCode } else { "TE-100" }
    $searchName = if ($teVar.productName) { [string]$teVar.productName } else { "Everyday Tee" }
    $searchByCode = Invoke-ApiJson -Method "Get" -Url ("$base/api/v1/suppliers/search-by-product?q=" + [uri]::EscapeDataString($searchCode)) -Session $ownerSession
    $searchByName = Invoke-ApiJson -Method "Get" -Url ("$base/api/v1/suppliers/search-by-product?q=" + [uri]::EscapeDataString($searchName)) -Session $ownerSession
    $codeVar = @($searchByCode.Body.variants) | Where-Object { $_.variantId -eq $teVarId } | Select-Object -First 1
    $nameVar = @($searchByName.Body.variants) | Where-Object { $_.variantId -eq $teVarId } | Select-Object -First 1
    $sup1InCode = if ($codeVar) { @($codeVar.suppliers) | Where-Object { $_.supplierId -eq $sup1Id } | Select-Object -First 1 } else { $null }
    $demoInCode = if ($codeVar) { @($codeVar.suppliers) | Where-Object { $_.supplierName -eq "Dhaka Knitwear Ltd" } | Select-Object -First 1 } else { $null }
    $sup1InName = if ($nameVar) { @($nameVar.suppliers) | Where-Object { $_.supplierId -eq $sup1Id } | Select-Object -First 1 } else { $null }
    $demoInName = if ($nameVar) { @($nameVar.suppliers) | Where-Object { $_.supplierName -eq "Dhaka Knitwear Ltd" } | Select-Object -First 1 } else { $null }
    Assert-Step "Search by product code and name returns both suppliers with right last price" (
        $null -ne $sup1InCode -and $null -ne $demoInCode -and
        $null -ne $sup1InName -and $null -ne $demoInName -and
        [decimal]$sup1InCode.lastUnitCost -eq $higherCost -and
        [decimal]$sup1InName.lastUnitCost -eq $higherCost
    )

    $histResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/variants/$teVarId/purchase-history?page=0&size=10" -Session $ownerSession
    Assert-Step "Fetch variant purchase history and statistics" ($histResp.Status -eq 200 -and $histResp.Body.items.Count -ge 2 -and [decimal]$histResp.Body.stats.lastUnitCost -eq $higherCost)

    # Restock suggestions & create a SUGGESTION draft PO from them
    $restockVarId = $restockVar.id
    $null = Invoke-ApiJson -Method "Put" -Url "$base/api/v1/suppliers/$sup1Id/products/$restockVarId" -Session $ownerSession -Body '{"supplierSku":"SMK-RST","agreedUnitCost":300.00,"preferred":false}'
    $dmStockResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/inventory/stock?locationId=$dmId&q=$($restockVar.sku)" -Session $ownerSession
    $dmRow = @($dmStockResp.Body) | Where-Object { $_.variantId -eq $restockVarId } | Select-Object -First 1
    $dmAvail = if ($dmRow) { [int]$dmRow.available } else { 0 }
    $polResp = Invoke-ApiJson -Method "Put" -Url "$base/api/v1/inventory/policies" -Session $ownerSession -Body (@{
        locationId        = $dmId
        variantId         = $restockVarId
        reorderPoint      = ($dmAvail + 100)
        targetStock       = ($dmAvail + 150)
        onlineSafetyStock = 0
    } | ConvertTo-Json -Compress)
    Assert-Step "Ensure reorder policy triggers restock suggestion" ($polResp.Status -eq 200)

    $suggResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/procurement/restock-suggestions?locationId=$dmId" -Session $ownerSession
    $suggItem = $null
    $suggSupId = $null
    foreach ($g in @($suggResp.Body.groups)) {
        $match = @($g.items) | Where-Object { $_.variantId -eq $restockVarId } | Select-Object -First 1
        if ($match) {
            $suggItem = $match
            $suggSupId = $g.supplierId
            break
        }
    }
    Assert-Step "Fetch grouped restock suggestions at DM" ($suggResp.Status -eq 200 -and $null -ne $suggItem -and $suggItem.suggestedQuantity -ge 1)

    $suggDraft = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/purchase-orders" -Session $ownerSession -Body (@{
        supplierId            = $suggSupId
        destinationLocationId = $dmId
        source                = "SUGGESTION"
        note                  = "Smoke suggestion draft $smkSuffix"
        lines                 = @(@{ variantId = $restockVarId; quantity = [int]$suggItem.suggestedQuantity })
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Create draft PO from restock suggestion" ($suggDraft.Status -eq 201 -and $suggDraft.Body.source -eq "SUGGESTION" -and $suggDraft.Body.status -eq "DRAFT")

    $qpVarFinal = if ($qpVar) { $qpVar } else { $restockVar }
    $qpKey = "smk-qp-$smkSuffix"
    $qpResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/purchase-orders/quick" -Session $ownerSession -Headers @{ "Idempotency-Key" = $qpKey } -Body (@{
        supplierId            = $sup2Id
        destinationLocationId = $whId
        challanNumber         = "QP-CH-$smkSuffix"
        note                  = "Smoke quick purchase"
        lines                 = @(@{ variantId = $qpVarFinal.id; quantity = 2; unitCost = 1200.00 })
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Run atomic quick purchase (201)" ($qpResp.Status -eq 201 -and $qpResp.Body.purchaseOrder.source -eq "QUICK" -and $qpResp.Body.purchaseOrder.status -eq "RECEIVED" -and $null -ne $qpResp.Body.receipt -and -not [string]::IsNullOrWhiteSpace($qpResp.Body.receipt.receiptNumber))

    # --- Phase 7B smoke extensions ---
    # 7B-1: Create temporary user and verify duplicate permission override returns 422 VALIDATION_FAILED
    $smkUserResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/users/create" -Session $ownerSession -Body (@{
        username    = "smk.user.$smkSuffix"
        fullName    = "Smoke Test Staff $smkSuffix"
        accountType = "STAFF"
        password    = "SmokePass#1234"
    } | ConvertTo-Json -Compress)
    Assert-Step "Create temporary staff user for Phase 7B smoke (201)" ($smkUserResp.Status -eq 201)
    $smkUserId = $smkUserResp.Body.id

    $dupOverride = Invoke-ApiJson -Method "Put" -Url "$base/api/v1/users/$smkUserId/overrides" -Session $ownerSession -Body '{"overrides":[{"permission":"POS_SELL","effect":"ALLOW"},{"permission":"POS_SELL","effect":"ALLOW"}]}'
    Assert-Step "Reject duplicate permission override with 422 VALIDATION_FAILED" ($dupOverride.Status -eq 422 -and $dupOverride.Body.errorCode -eq "VALIDATION_FAILED")

    # 7B-2: Assign staff user to DM branch (already has demo primary manager) -> 201 Created
    $staffAssign = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/assignments" -Session $ownerSession -Body (@{
        userId          = $smkUserId
        locationId      = $dmId
        assignmentType  = "STAFF"
        replaceExisting = $false
    } | ConvertTo-Json -Compress)
    Assert-Step "Assign staff to branch with primary manager (201)" ($staffAssign.Status -eq 201)

    # 7B-3: Create brand + nested category, assign to product, verify category filter
    $brandResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/brands" -Session $ownerSession -Body (@{ name = "SmokeBrand $smkSuffix" } | ConvertTo-Json -Compress)
    Assert-Step "Create brand (201)" ($brandResp.Status -eq 201)
    $brandId = $brandResp.Body.id

    $rootCatResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/categories" -Session $ownerSession -Body (@{ name = "SmokeRootCat $smkSuffix" } | ConvertTo-Json -Compress)
    Assert-Step "Create root category (201)" ($rootCatResp.Status -eq 201)
    $rootCatId = $rootCatResp.Body.id

    $childCatResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/categories" -Session $ownerSession -Body (@{ name = "SmokeChildCat $smkSuffix"; parentId = $rootCatId } | ConvertTo-Json -Compress)
    Assert-Step "Create child category (201)" ($childCatResp.Status -eq 201)
    $childCatId = $childCatResp.Body.id

    $taxProdResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/products" -Session $ownerSession -Body (@{
        productCode = "SMK7B-$smkSuffix"
        name        = "Smoke Taxonomy Shirt $smkSuffix"
        categoryId  = $childCatId
        brandId     = $brandId
    } | ConvertTo-Json -Compress)
    Assert-Step "Create product linked to nested category and brand (201)" ($taxProdResp.Status -eq 201)
    $taxProdId = $taxProdResp.Body.id

    $catFilterResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/products?categoryId=$childCatId&size=20" -Session $ownerSession
    $filteredMatch = @($catFilterResp.Body.items) | Where-Object { $_.id -eq $taxProdId } | Select-Object -First 1
    Assert-Step "Filter GET /catalog/products by categoryId returns created product" ($catFilterResp.Status -eq 200 -and $null -ne $filteredMatch)

    # P11-C: Create and physically delete an unused category and brand
    $unusedCatCreate = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/categories" -Session $ownerSession -Body (@{ name = "SmokeUnusedCat $smkSuffix" } | ConvertTo-Json -Compress)
    $unusedCatDel = Invoke-ApiJson -Method "Delete" -Url "$base/api/v1/catalog/categories/$($unusedCatCreate.Body.id)" -Session $ownerSession
    $unusedBrandCreate = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/brands" -Session $ownerSession -Body (@{ name = "SmokeUnusedBrand $smkSuffix" } | ConvertTo-Json -Compress)
    $unusedBrandDel = Invoke-ApiJson -Method "Delete" -Url "$base/api/v1/catalog/brands/$($unusedBrandCreate.Body.id)" -Session $ownerSession
    Assert-Step "Delete unused category and brand (204/204)" ($unusedCatCreate.Status -eq 201 -and $unusedCatDel.Status -eq 204 -and $unusedBrandCreate.Status -eq 201 -and $unusedBrandDel.Status -eq 204)

    # 7B-4: Branch-only online order confirmed with fulfillmentLocationId = DM increases DM reserved and leaves WH reserved unchanged
    $brSku = "SMK7B-DM-$smkSuffix"
    $brBarcode = "89077" + [string](Get-Random -Minimum 10000000 -Maximum 99999999)
    $varCreate = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/products/$taxProdId/variants" -Session $ownerSession -Body (@{
        sku          = $brSku
        color        = "Navy"
        size         = "M"
        sellingPrice = 1100.00
        barcode      = $brBarcode
    } | ConvertTo-Json -Compress)
    Assert-Step "Create variant for branch-fulfilment smoke (201)" ($varCreate.Status -eq 201 -and $varCreate.Body.isActive -eq $true) "status=$($varCreate.Status) body=$($varCreate.Raw)"
    $brVarId = $varCreate.Body.id

    $dmQpKey = "smk-dm-qp-$smkSuffix"
    $dmQp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/purchase-orders/quick" -Session $ownerSession -Headers @{ "Idempotency-Key" = $dmQpKey } -Body (@{
        supplierId            = $sup2Id
        destinationLocationId = $dmId
        challanNumber         = "DM-CH-$smkSuffix"
        note                  = "Smoke branch-only stock"
        lines                 = @(@{ variantId = $brVarId; quantity = 5; unitCost = 600.00 })
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Seed branch-only stock at DM via quick purchase (201)" ($dmQp.Status -eq 201 -and $null -ne $dmQp.Body.receipt) "status=$($dmQp.Status) body=$($dmQp.Raw)"

    $availBefore = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/availability?sku=$brSku" -Session $ownerSession
    $whBeforeRow = @($availBefore.Body.items[0].locations) | Where-Object { $_.locationId -eq $whId } | Select-Object -First 1
    $dmBeforeRow = @($availBefore.Body.items[0].locations) | Where-Object { $_.locationId -eq $dmId } | Select-Object -First 1
    $whResBefore = [int]$whBeforeRow.reserved
    $dmResBefore = [int]$dmBeforeRow.reserved

    $brOrdResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/manual" -Session $ownerSession -Body (@{
        customerName = "DM Smoke Buyer"
        phone        = "01711334455"
        address      = "Road 7, Dhanmondi"
        district     = "Dhaka"
        lines        = @(@{ sku = $brSku; quantity = 2 })
        paymentMode  = "COD"
        confirmNow   = $false
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Create pending manual order for DM-only stock (201)" ($brOrdResp.Status -eq 201)
    $brOrdId = $brOrdResp.Body.id

    $brConfirm = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$brOrdId/confirm" -Session $ownerSession -Body (@{
        fulfillmentLocationId = $dmId
        note                  = "Smoke fulfil from DM"
    } | ConvertTo-Json -Compress)
    Assert-Step "Confirm order fulfilling from DM branch (200)" ($brConfirm.Status -eq 200 -and $brConfirm.Body.fulfillmentLocationId -eq $dmId)

    $availAfter = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/availability?sku=$brSku" -Session $ownerSession
    $whAfterRow = @($availAfter.Body.items[0].locations) | Where-Object { $_.locationId -eq $whId } | Select-Object -First 1
    $dmAfterRow = @($availAfter.Body.items[0].locations) | Where-Object { $_.locationId -eq $dmId } | Select-Object -First 1
    Assert-Step "WH reserved unchanged and DM reserved increased by 2" ([int]$whAfterRow.reserved -eq $whResBefore -and [int]$dmAfterRow.reserved -eq ($dmResBefore + 2))

    # 7B-5: Permission catalogue contains no AI module or permission
    $permsResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/permissions" -Session $ownerSession
    $hasAiEntry = ($permsResp.Raw -match '"AI_USE"' -or $permsResp.Raw -match '"AI"')
    Assert-Step "Permission catalogue contains no AI entry" ($permsResp.Status -eq 200 -and -not $hasAiEntry)

    # -------------------------------------------------------------------------
    # Phase 8: Costs, allocation, capital, profit reports, CSV & Action Center
    # -------------------------------------------------------------------------
    # P8-1: Owner reads overview for a far-past empty range, then TODAY
    $pastOverview = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/overview?from=2010-01-01&to=2010-01-31" -Session $ownerSession
    Assert-Step "Overview far-past empty range returns 200 and zero sales" ($pastOverview.Status -eq 200 -and [decimal]$pastOverview.Body.kpis.netSales.current -eq 0)

    $todayBefore = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/overview?preset=TODAY" -Session $ownerSession
    Assert-Step "Overview TODAY returns 200 with KPI & profit fields" ($todayBefore.Status -eq 200 -and $null -ne $todayBefore.Body.kpis.grossProfit -and $null -ne $todayBefore.Body.kpis.operatingProfit)
    $netSalesBefore = [decimal]$todayBefore.Body.kpis.netSales.current
    $grossBefore = [decimal]$todayBefore.Body.kpis.grossProfit.current
    $curMonthStr = ([string]$todayBefore.Body.range.from).Substring(0, 7)

    # P8-2: Cashier completes a live POS sale at DM -> netSales rises by line net amount and grossProfit by (net - cost)
    $cashierSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $cashierSession
    $cashierLogin = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/login" -Session $cashierSession -Body '{"accountKey":"cashier"}'
    Assert-Step "Demo cashier login for Phase 8 POS check" ($cashierLogin.Status -eq 200)

    $sessCheck = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/pos/sessions/current?locationId=$dmId" -Session $cashierSession
    # P11-D: Search product by name via POS-scoped variant endpoint (no cost keys for cashier)
    $posSearch = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/variants?q=$([Uri]::EscapeDataString($prodResp.Body.name))&activeOnly=true&scope=POS&locationId=$dmId&size=20" -Session $cashierSession
    $posFirst = @($posSearch.Body.items) | Select-Object -First 1
    $posHasNoCostKeys = ($null -ne $posFirst) -and ($null -eq $posFirst.PSObject.Properties["costPrice"]) -and ($null -eq $posFirst.PSObject.Properties["cost"]) -and ($null -eq $posFirst.PSObject.Properties["belowCost"])
    Assert-Step "POS name search returns promo pricing and stock without cost keys" ($posSearch.Status -eq 200 -and $posHasNoCostKeys -and $null -ne $posFirst.netUnitPrice -and $null -ne $posFirst.availableQuantity)
    if ($sessCheck.Status -eq 200 -and $null -eq $sessCheck.Body.session) {
        $openSess = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/pos/sessions" -Session $cashierSession -Body (@{
            locationId = $dmId
            openingCash = 2000.00
        } | ConvertTo-Json -Compress)
        Assert-Step "Open DM cash session for cashier (201)" ($openSess.Status -eq 201) "status=$($openSess.Status) body=$($openSess.Raw)"
    }

    $posKey = "smk-p8-pos-$smkSuffix"
    $posSale = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/pos/sales" -Session $cashierSession -Headers @{ "Idempotency-Key" = $posKey } -Body (@{
        locationId = $dmId
        lines = @(@{ variantId = $brVarId; quantity = 1 })
        payment = @{ method = "CASH"; tendered = 1200.00 }
        idempotencyKey = $posKey
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Cashier records live POS sale on DM-stocked variant (201)" ($posSale.Status -eq 201) "status=$($posSale.Status) body=$($posSale.Raw)"
    $soldLine = $posSale.Body.lines[0]
    $expectedNetDelta = [decimal]$soldLine.lineTotal - [decimal]$soldLine.taxAmount
    $expectedGrossDelta = $expectedNetDelta - 600.00

    $todayAfterSale = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/overview?preset=TODAY" -Session $ownerSession
    $netSalesAfter = [decimal]$todayAfterSale.Body.kpis.netSales.current
    $grossAfter = [decimal]$todayAfterSale.Body.kpis.grossProfit.current
    Assert-Step "Overview TODAY netSales rises by exact net line amount and grossProfit by (net - cost)" (
        [Math]::Abs(($netSalesAfter - $netSalesBefore) - $expectedNetDelta) -lt 0.01 -and
        [Math]::Abs(($grossAfter - $grossBefore) - $expectedGrossDelta) -lt 0.01
    ) "netDelta=$($netSalesAfter - $netSalesBefore) expectedNet=$expectedNetDelta grossDelta=$($grossAfter - $grossBefore) expectedGross=$expectedGrossDelta"

    # P8-3: Monthly cost entry + schedule update reflect in P&L operating expenses
    $catsResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/costs/categories" -Session $ownerSession
    $otherCat = @($catsResp.Body) | Where-Object { $_.code -eq "OTHER" } | Select-Object -First 1
    $waterCat = @($catsResp.Body) | Where-Object { $_.code -eq "WATER" } | Select-Object -First 1
    Assert-Step "Cost categories loaded (>= 10)" ($catsResp.Status -eq 200 -and $null -ne $otherCat -and $null -ne $waterCat)

    $pnlBeforeCost = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/profit-loss?preset=TODAY&locationId=$dmId" -Session $ownerSession
    $dmGridBefore = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/costs/grid?month=$curMonthStr&locationId=$dmId" -Session $ownerSession
    $otherCellBefore = @($dmGridBefore.Body.rows) | Where-Object { $_.categoryId -eq $otherCat.id } | Select-Object -First 1
    $waterCellBefore = @($dmGridBefore.Body.rows) | Where-Object { $_.categoryId -eq $waterCat.id } | Select-Object -First 1
    $newOtherAmt = [decimal]$otherCellBefore.amount + 310.00
    $newWaterAmt = [decimal]$waterCellBefore.amount + 620.00

    $entrySet = Invoke-ApiJson -Method "Put" -Url "$base/api/v1/costs/entries" -Session $ownerSession -Body (@{
        locationId = $dmId
        categoryId = $otherCat.id
        month      = $curMonthStr
        amount     = $newOtherAmt
        note       = "Smoke P8 cost entry bump"
    } | ConvertTo-Json -Compress)
    Assert-Step "Set monthly cost entry (200)" ($entrySet.Status -eq 200)

    $schedSet = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/costs/schedules" -Session $ownerSession -Body (@{
        locationId     = $dmId
        categoryId     = $waterCat.id
        effectiveMonth = $curMonthStr
        amount         = $newWaterAmt
        note           = "Smoke P8 water schedule bump"
    } | ConvertTo-Json -Compress)
    Assert-Step "Set monthly cost schedule (201)" ($schedSet.Status -eq 201)

    $pnlAfterCost = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/profit-loss?preset=TODAY&locationId=$dmId" -Session $ownerSession
    Assert-Step "P&L operating expenses increases after cost writes" ([decimal]$pnlAfterCost.Body.current.operatingExpenses -gt [decimal]$pnlBeforeCost.Body.current.operatingExpenses)

    # P8-4: Cost preview is non-mutating
    $gridPrePreview = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/costs/grid?month=$curMonthStr&locationId=$dmId" -Session $ownerSession
    $otherPreAmt = [decimal](@($gridPrePreview.Body.rows) | Where-Object { $_.categoryId -eq $otherCat.id } | Select-Object -First 1).amount
    $previewResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/costs/preview" -Session $ownerSession -Body (@{
        preset     = "TODAY"
        locationId = $dmId
        categoryId = $otherCat.id
        month      = $curMonthStr
        amount     = ($otherPreAmt + 5000.00)
    } | ConvertTo-Json -Compress)
    $gridPostPreview = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/costs/grid?month=$curMonthStr&locationId=$dmId" -Session $ownerSession
    $otherPostAmt = [decimal](@($gridPostPreview.Body.rows) | Where-Object { $_.categoryId -eq $otherCat.id } | Select-Object -First 1).amount
    Assert-Step "POST /costs/preview simulates delta and writes nothing" ($previewResp.Status -eq 200 -and [decimal]$previewResp.Body.deltaOperatingExpenses -gt 0 -and $otherPostAmt -eq $otherPreAmt)

    # P8-5: Allocation rule (EQUAL, BY_SALES, CUSTOM_PERCENT) & split sum verification
    $allocSave = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/costs/allocation" -Session $ownerSession -Body (@{
        effectiveMonth = $curMonthStr
        method         = "EQUAL"
        shares         = @()
        note           = "Smoke equal allocation check"
    } | ConvertTo-Json -Depth 3 -Compress)
    $allocPrev = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/costs/allocation/preview?month=$curMonthStr" -Session $ownerSession
    $allocSum = 0.0
    foreach ($a in @($allocPrev.Body.allocations)) { $allocSum += [decimal]$a.amount }
    Assert-Step "Allocation rule EQUAL saved (201) and split parts sum strictly to centralTotal" ($allocSave.Status -eq 201 -and $allocPrev.Status -eq 200 -and [Math]::Abs($allocSum - [decimal]$allocPrev.Body.centralTotal) -lt 0.01)

    $allocBySales = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/costs/allocation" -Session $ownerSession -Body (@{
        effectiveMonth = $curMonthStr
        method         = "BY_SALES"
        shares         = @()
        note           = "Smoke BY_SALES allocation check"
    } | ConvertTo-Json -Depth 3 -Compress)
    Assert-Step "Allocation rule BY_SALES saved (201)" ($allocBySales.Status -eq 201)

    $allocLocIds = @($allocPrev.Body.allocations | ForEach-Object { $_.locationId })
    $shareCount = $allocLocIds.Count
    $customShares = @()
    if ($shareCount -gt 0) {
        $basePct = [Math]::Floor((10000 / $shareCount)) / 100
        $remPct = [Math]::Round(100.0 - ($basePct * $shareCount), 2)
        for ($i = 0; $i -lt $shareCount; $i++) {
            $pct = if ($i -eq 0) { $basePct + $remPct } else { $basePct }
            $customShares += @{ locationId = $allocLocIds[$i]; percent = $pct }
        }
    }
    $allocCustom = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/costs/allocation" -Session $ownerSession -Body (@{
        effectiveMonth = $curMonthStr
        method         = "CUSTOM_PERCENT"
        shares         = $customShares
        note           = "Smoke CUSTOM_PERCENT allocation check"
    } | ConvertTo-Json -Depth 4 -Compress)
    Assert-Step "Allocation rule CUSTOM_PERCENT (exact 100%) saved (201)" ($allocCustom.Status -eq 201)

    # P8-6: Capital entry, profit.csv export, Action Center
    $capPost = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/capital" -Session $ownerSession -Body (@{
        entryType = "INVESTMENT"
        amount    = 1000.00
        note      = "Smoke capital check $smkSuffix"
    } | ConvertTo-Json -Compress)
    Assert-Step "Record owner capital entry (201)" ($capPost.Status -eq 201)

    $csvResp = Invoke-WebRequest -UseBasicParsing -Method Get -Uri "$base/api/v1/reports/profit.csv?preset=TODAY" -WebSession $ownerSession -ErrorAction Stop
    Assert-Step "Download GET /reports/profit.csv (200)" ($csvResp.StatusCode -eq 200 -and $csvResp.Content -match "Net sales") "status=$($csvResp.StatusCode)"

    $acOwnerResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/action-center" -Session $ownerSession
    Assert-Step "Owner Action Center returns at least one insight (200)" ($acOwnerResp.Status -eq 200 -and [int]$acOwnerResp.Body.totalCount -ge 1) "status=$($acOwnerResp.Status) body=$($acOwnerResp.Raw)"

    # P8-7: Branch manager scoping & company-total/central-cost privacy
    $mgrSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $mgrSession
    $mgrLogin = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/demo/login" -Session $mgrSession -Body '{"accountKey":"manager-dm"}'
    Assert-Step "DM manager login for Phase 8 privacy check" ($mgrLogin.Status -eq 200)

    $utLoc = @($locsResp.Body) | Where-Object { $_.code -eq "UT" } | Select-Object -First 1
    $mgrOverview = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/overview?preset=TODAY" -Session $mgrSession
    $mgrUtOverview = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/overview?preset=TODAY&locationId=$($utLoc.id)" -Session $mgrSession
    $mgrCap = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/capital" -Session $mgrSession
    $mgrAlloc = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/costs/allocation" -Session $mgrSession
    Assert-Step "Manager overview hides company scope (false), returns 404 on UT, 403 on capital & allocation" (
        $mgrOverview.Status -eq 200 -and
        $mgrOverview.Body.scope.companyScope -eq $false -and
        $mgrUtOverview.Status -eq 404 -and
        $mgrCap.Status -eq 403 -and
        $mgrAlloc.Status -eq 403
    ) "overview=$($mgrOverview.Status) companyScope=$($mgrOverview.Body.scope.companyScope) ut=$($mgrUtOverview.Status) cap=$($mgrCap.Status) alloc=$($mgrAlloc.Status)"

    # 14. Phase 12: Multi-tenant business provisioning via dev hook + HTTP isolation
    $smkLow = $smkSuffix.ToLowerInvariant()
    $bizBSlug = "smk-$smkLow"
    $bizBName = "Smoke Tenant $smkSuffix"
    $bizBOwner = "smk.tenant.$smkLow"
    $bizBPass = "SmokePass#$smkSuffix"
    $provResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/dev/tenancy/businesses" -Session $ownerSession -Body (@{
        businessName  = $bizBName
        slug          = $bizBSlug
        ownerUsername = $bizBOwner
        ownerEmail    = "$bizBOwner@example.com"
        ownerPassword = $bizBPass
    } | ConvertTo-Json -Compress)
    Assert-Step "Provision second business via dev hook (201)" (
        $provResp.Status -eq 201 -and
        $provResp.Body.slug -eq $bizBSlug -and
        $provResp.Body.status -eq "ACTIVE"
    ) "status=$($provResp.Status)"
    $bizBId = $provResp.Body.businessId

    $tenantBSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $tenantBSession
    $bLogin = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/login" -Session $tenantBSession -Body (@{
        identifier = $bizBOwner
        password   = $bizBPass
    } | ConvertTo-Json -Compress)
    Assert-Step "Login as newly provisioned tenant B owner (200)" ($bLogin.Status -eq 200)

    $bMe = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/me" -Session $tenantBSession
    Assert-Step "Tenant B /auth/me returns B business metadata" ($bMe.Status -eq 200 -and $bMe.Body.business.id -eq $bizBId -and $bMe.Body.business.name -eq $bizBName)

    $locBResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/locations" -Session $tenantBSession -Body (@{
        code         = "B$($smkSuffix.Substring(0,4))"
        name         = "TenantB Loc $smkSuffix"
        locationType = "BRANCH"
    } | ConvertTo-Json -Compress)
    $catBResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/categories" -Session $tenantBSession -Body (@{
        name = "TenantB Cat $smkSuffix"
    } | ConvertTo-Json -Compress)
    Assert-Step "Tenant B creates isolated location and category (201)" ($locBResp.Status -eq 201 -and $catBResp.Status -eq 201)
    $locBId = $locBResp.Body.id

    $bLocs = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/locations" -Session $tenantBSession
    $bOrderCross = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/$sfOrdId" -Session $tenantBSession
    $bSkuSearch = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/variants?q=TE-100-BLK" -Session $tenantBSession
    $aLocCross = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/locations/$locBId" -Session $ownerSession
    $aCats = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/catalog/categories?size=100" -Session $ownerSession
    Assert-Step "HTTP isolation verified between demo business and provisioned tenant B" (
        $bLocs.Status -eq 200 -and -not $bLocs.Raw.Contains("Dhanmondi") -and $bLocs.Raw.Contains("TenantB Loc $smkSuffix") -and
        $bOrderCross.Status -eq 404 -and
        $bSkuSearch.Status -eq 200 -and $bSkuSearch.Body.items.Count -eq 0 -and
        $aLocCross.Status -eq 404 -and
        $aCats.Status -eq 200 -and -not $aCats.Raw.Contains("TenantB Cat $smkSuffix")
    )

    Write-Host ""
    Write-Host ("All {0} local smoke checks passed." -f $passed) -ForegroundColor Cyan
} finally {
    if ($proc -and -not $proc.HasExited) {
        Stop-Process -Id $proc.Id -Force
        Write-Host "Stopped local backend process (PID $($proc.Id))."
    }
    Remove-Item $outLog, $errLog -Force -ErrorAction SilentlyContinue
}
