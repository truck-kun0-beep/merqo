param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$InitialOwnerPassword = "a-long-local-test-password-1"
)

$ErrorActionPreference = "Stop"
$base = $BaseUrl.TrimEnd('/')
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
        $json = try { if ($resp.Content) { $resp.Content | ConvertFrom-Json } else { $null } } catch { $null }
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

function Invoke-MultipartCsv {
    param(
        [string]$Url,
        [Microsoft.PowerShell.Commands.WebRequestSession]$Session,
        [string]$CsvContent,
        [string]$FileName = "fresh-products.csv"
    )
    $boundary = "----MerqoFreshBoundary" + [guid]::NewGuid().ToString("N")
    $nl = "`r`n"
    $payloadText = (
        "--$boundary$nl" +
        "Content-Disposition: form-data; name=`"file`"; filename=`"$FileName`"$nl" +
        "Content-Type: text/csv$nl$nl" +
        "$CsvContent$nl" +
        "--$boundary--$nl"
    )
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($payloadText)
    $csrfCookie = $Session.Cookies.GetCookies([uri]$base) | Where-Object { $_.Name -eq "XSRF-TOKEN" } | Select-Object -First 1
    $headers = @{}
    if ($csrfCookie) { $headers["X-XSRF-TOKEN"] = $csrfCookie.Value }
    try {
        $resp = Invoke-WebRequest -Uri $Url -Method Post -WebSession $Session -Headers $headers -ContentType "multipart/form-data; boundary=$boundary" -Body $bytes -UseBasicParsing
        $json = try { if ($resp.Content) { $resp.Content | ConvertFrom-Json } else { $null } } catch { $null }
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

function Login-WithForcedPasswordChange {
    param(
        [string]$Username,
        [string]$TempPassword,
        [string]$NewPassword
    )
    $sess = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $sess
    $login1 = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/login" -Session $sess -Body (@{
        identifier = $Username
        password   = $TempPassword
    } | ConvertTo-Json -Compress)
    if ($login1.Status -ne 200 -or $login1.Body.mustChangePassword -ne $true) {
        return $null
    }
    $chg = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/change-password" -Session $sess -Body (@{
        currentPassword = $TempPassword
        newPassword     = $NewPassword
    } | ConvertTo-Json -Compress)
    if ($chg.Status -ne 204) {
        return $null
    }
    $null = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/logout" -Session $sess
    $sess2 = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $sess2
    $login2 = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/login" -Session $sess2 -Body (@{
        identifier = $Username
        password   = $NewPassword
    } | ConvertTo-Json -Compress)
    if ($login2.Status -ne 200 -or $login2.Body.mustChangePassword -ne $false) {
        return $null
    }
    return [pscustomobject]@{ Session = $sess2; User = $login2.Body }
}

Write-Host "Running Merqo fresh-start smoke check against $base ..."

# 1. /auth/status & /demo/accounts
$anonSess = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$statusResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $anonSess
Assert-Step "GET /auth/status shows demoMode=false and omits businessName" (
    $statusResp.Status -eq 200 -and
    $statusResp.Body.demoMode -eq $false -and
    $null -eq $statusResp.Body.businessName
)

$demoAccts = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/demo/accounts" -Session $anonSess
Assert-Step "GET /demo/accounts returns 404 in fresh mode" ($demoAccts.Status -eq 404)

# 2. Owner logs in with initial password -> forced password change -> re-login
$ownerFirstSess = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $ownerFirstSess
$ownerFirst = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/login" -Session $ownerFirstSess -Body (@{
    identifier = "owner"
    password   = $InitialOwnerPassword
} | ConvertTo-Json -Compress)
Assert-Step "Owner initial sign-in requires password change" ($ownerFirst.Status -eq 200 -and $ownerFirst.Body.mustChangePassword -eq $true)

$blockedBeforeChange = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/settings" -Session $ownerFirstSess
Assert-Step "Owner blocked from business endpoints before changing password (403)" ($blockedBeforeChange.Status -eq 403)

$newOwnerPass = "FreshOwnerStrongPass!99"
$chgPass = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/change-password" -Session $ownerFirstSess -Body (@{
    currentPassword = $InitialOwnerPassword
    newPassword     = $newOwnerPass
} | ConvertTo-Json -Compress)
Assert-Step "Owner changes password (204)" ($chgPass.Status -eq 204)

$null = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/logout" -Session $ownerFirstSess
$ownerSess = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$null = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/status" -Session $ownerSess
$ownerRelogin = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/auth/login" -Session $ownerSess -Body (@{
    identifier = "owner"
    password   = $newOwnerPass
} | ConvertTo-Json -Compress)
Assert-Step "Owner re-logs in cleanly after password change" ($ownerRelogin.Status -eq 200 -and $ownerRelogin.Body.mustChangePassword -eq $false)

# 3. Business profile in Settings
$settingsSave = Invoke-ApiJson -Method "Put" -Url "$base/api/v1/settings" -Session $ownerSess -Body (@{
    values = @{
        "business.name"    = "Fresh Atelier"
        "business.phone"   = "01700000100"
        "business.address" = "House 12, Road 4, Banani, Dhaka"
        "receipt.footer"   = "Thanks for shopping at Fresh Atelier"
    }
} | ConvertTo-Json -Depth 3 -Compress)
Assert-Step "Save business profile settings" ($settingsSave.Status -eq 200 -and $settingsSave.Body."business.name" -eq "Fresh Atelier")

$meAfterSettings = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/auth/me" -Session $ownerSess
Assert-Step "Signed-in /auth/me reflects updated business name" ($meAfterSettings.Status -eq 200 -and $meAfterSettings.Body.businessName -eq "Fresh Atelier")

# 4. Create warehouse (order desk) + two branches + category + brand
$whResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/locations" -Session $ownerSess -Body (@{
    code         = "WH1"
    name         = "Central Warehouse"
    locationType = "WAREHOUSE"
    address      = "Tejgaon Industrial Area, Dhaka"
    phone        = "01700000101"
} | ConvertTo-Json -Compress)
$whId = $whResp.Body.id
$whDeskResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/locations/$whId/online-fulfillment" -Session $ownerSess
$br1Resp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/locations" -Session $ownerSess -Body (@{
    code         = "BR1"
    name         = "Banani Flagship"
    locationType = "BRANCH"
    address      = "Banani Road 11, Dhaka"
    phone        = "01700000102"
} | ConvertTo-Json -Compress)
$br1Id = $br1Resp.Body.id
$br2Resp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/locations" -Session $ownerSess -Body (@{
    code         = "BR2"
    name         = "Uttara Branch"
    locationType = "BRANCH"
    address      = "Uttara Sector 11, Dhaka"
    phone        = "01700000103"
} | ConvertTo-Json -Compress)
$br2Id = $br2Resp.Body.id
Assert-Step "Create online-fulfillment warehouse + two branches" (
    $whResp.Status -eq 201 -and $whDeskResp.Status -eq 200 -and $whDeskResp.Body.isOnlineFulfillment -eq $true -and
    $br1Resp.Status -eq 201 -and $br2Resp.Status -eq 201
)

$catResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/categories" -Session $ownerSess -Body '{"name":"Apparel"}'
$brandResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/catalog/brands" -Session $ownerSess -Body '{"name":"Atelier Basics"}'
Assert-Step "Create category and brand" ($catResp.Status -eq 201 -and $brandResp.Status -eq 201)

# 5. CSV import of 6 products with opening stock at warehouse + stock check + transfer batch to BR1
$csvLines = @(
    "product_code,product_name,category,brand,color,size,other,sku,barcode,selling_price,cost,opening_qty"
    "FR001,Fresh Classic Tee,Apparel,Atelier Basics,Black,M,,FR-001-BLK,8901000000011,900.00,450.00,25"
    "FR002,Fresh Polo Shirt,Apparel,Atelier Basics,Navy,L,,FR-002-NVY,8901000000028,1200.00,600.00,20"
    "FR003,Fresh Chino Pant,Apparel,Atelier Basics,Khaki,32,,FR-003-KHK,8901000000035,1600.00,850.00,15"
    "FR004,Fresh Linen Shirt,Apparel,Atelier Basics,White,M,,FR-004-WHT,8901000000042,1500.00,800.00,12"
    "FR005,Fresh Zip Hoodie,Apparel,Atelier Basics,Grey,XL,,FR-005-GRY,8901000000059,2200.00,1200.00,10"
    "FR006,Fresh Canvas Cap,Apparel,Atelier Basics,Olive,One,,FR-006-OLV,8901000000066,650.00,300.00,30"
) -join "`n"

$impResp = Invoke-MultipartCsv -Url "$base/api/v1/catalog/import/commit?openingLocationId=$whId" -Session $ownerSess -CsvContent $csvLines
$whStockResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/inventory/stock?locationId=$whId" -Session $ownerSess
Assert-Step "CSV import 6 products with warehouse opening stock" (
    ($impResp.Status -eq 200 -or $impResp.Status -eq 201) -and
    $whStockResp.Status -eq 200 -and
    @($whStockResp.Body).Count -eq 6
)

$fr1Row = @($whStockResp.Body) | Where-Object { $_.sku -eq "FR-001-BLK" } | Select-Object -First 1
$fr2Row = @($whStockResp.Body) | Where-Object { $_.sku -eq "FR-002-NVY" } | Select-Object -First 1
$fr1VarId = $fr1Row.variantId
$fr2VarId = $fr2Row.variantId

# Move 5 units of FR-001-BLK from WH1 -> BR1 so BR1 cashier can sell real stocked units
$txReq = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/transfers" -Session $ownerSess -Body (@{
    sourceLocationId      = $whId
    destinationLocationId = $br1Id
    note                  = "Initial branch stock"
    lines                 = @(@{ variantId = $fr1VarId; quantity = 5 })
} | ConvertTo-Json -Depth 4 -Compress)
$txId = $txReq.Body.id
$txApp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/transfers/$txId/approve" -Session $ownerSess -Body (@{ lines = @(@{ variantId = $fr1VarId; quantity = 5 }) } | ConvertTo-Json -Depth 4 -Compress)
$txDisp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/transfers/$txId/dispatch" -Session $ownerSess -Body (@{ lines = @(@{ variantId = $fr1VarId; quantity = 5 }) } | ConvertTo-Json -Depth 4 -Compress)
$txRec = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/transfers/$txId/receive" -Session $ownerSess -Body (@{ lines = @(@{ variantId = $fr1VarId; quantity = 5 }) } | ConvertTo-Json -Depth 4 -Compress)
Assert-Step "Transfer 5 units of FR-001-BLK from WH1 to BR1" ($txReq.Status -eq 201 -and $txApp.Status -eq 200 -and $txDisp.Status -eq 200 -and $txRec.Status -eq 200) "number=$($txRec.Body.number) statuses=$($txReq.Status)/$($txApp.Status)/$($txDisp.Status)/$($txRec.Status)"

# 6. Create manager + cashier, assign to BR1, verify manager's scope
$tplResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/permission-templates" -Session $ownerSess
$mgrTpl = @($tplResp.Body) | Where-Object { $_.code -match "MANAGER" } | Select-Object -First 1
$cashTpl = @($tplResp.Body) | Where-Object { $_.code -eq "CASHIER" } | Select-Object -First 1

$mgrCreate = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/users/create" -Session $ownerSess -Body (@{
    username    = "fresh.manager"
    fullName    = "Banani Manager"
    accountType = "MANAGER"
    templateIds = @($mgrTpl.id)
} | ConvertTo-Json -Depth 3 -Compress)
$cashCreate = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/users/create" -Session $ownerSess -Body (@{
    username    = "fresh.cashier"
    fullName    = "Banani Cashier"
    accountType = "STAFF"
    templateIds = @($cashTpl.id)
} | ConvertTo-Json -Depth 3 -Compress)
Assert-Step "Create manager and cashier accounts" ($mgrCreate.Status -eq 201 -and $cashCreate.Status -eq 201)

$mgrId = $mgrCreate.Body.id
$mgrTempPass = $mgrCreate.Body.temporaryPassword
$cashId = $cashCreate.Body.id
$cashTempPass = $cashCreate.Body.temporaryPassword

$mgrAssign = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/assignments" -Session $ownerSess -Body (@{
    userId = $mgrId; locationId = $br1Id; assignmentType = "MANAGER"; replaceExisting = $false
} | ConvertTo-Json -Compress)
$cashAssign = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/assignments" -Session $ownerSess -Body (@{
    userId = $cashId; locationId = $br1Id; assignmentType = "STAFF"; replaceExisting = $false
} | ConvertTo-Json -Compress)
Assert-Step "Assign manager and cashier to Banani branch" ($mgrAssign.Status -eq 201 -and $cashAssign.Status -eq 201)

$mgrAuth = Login-WithForcedPasswordChange -Username "fresh.manager" -TempPassword $mgrTempPass -NewPassword "MgrFreshPass!2026"
$mgrTempPass = $null
$mgrLocs = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/locations" -Session $mgrAuth.Session
$mgrOutOfScope = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/inventory/stock?locationId=$br2Id" -Session $mgrAuth.Session
Assert-Step "Manager scope limited to BR1 and blocks BR2" (
    $null -ne $mgrAuth -and
    $mgrLocs.Status -eq 200 -and @($mgrLocs.Body).Count -eq 1 -and $mgrLocs.Body[0].id -eq $br1Id -and
    ($mgrOutOfScope.Status -eq 403 -or $mgrOutOfScope.Status -eq 404)
)

# 7. Cashier opens cash session, makes sale, fetches receipt
$cashAuth = Login-WithForcedPasswordChange -Username "fresh.cashier" -TempPassword $cashTempPass -NewPassword "CashFreshPass!2026"
$cashTempPass = $null
Assert-Step "Cashier changes temporary password and logs in" ($null -ne $cashAuth)

$sessOpen = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/pos/sessions" -Session $cashAuth.Session -Body (@{
    locationId  = $br1Id
    openingCash = 1000.00
} | ConvertTo-Json -Compress)
Assert-Step "Cashier opens POS cash session at BR1" ($sessOpen.Status -eq 201)

$saleKey = "fresh-pos-" + [guid]::NewGuid().ToString("N")
$saleResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/pos/sales" -Session $cashAuth.Session -Headers @{ "Idempotency-Key" = $saleKey } -Body (@{
    locationId     = $br1Id
    lines          = @(@{ variantId = $fr1VarId; quantity = 1 })
    payment        = @{ method = "CASH"; tendered = 1000.00 }
    idempotencyKey = $saleKey
} | ConvertTo-Json -Depth 4 -Compress)
$saleId = $saleResp.Body.id
$receiptResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/pos/sales/$saleId/receipt" -Session $cashAuth.Session
Assert-Step "Cashier makes POS sale and fetches receipt" (
    $saleResp.Status -eq 201 -and
    $receiptResp.Status -eq 200 -and
    $receiptResp.Body.receiptNumber -eq $saleResp.Body.receiptNumber -and
    $receiptResp.Body.businessName -eq "Fresh Atelier"
)

# 8. Signed website order through integration API -> owner confirms -> check reservation (+ record verified advance so Cash != Net Sales)
$intKeyResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/integration/clients" -Session $ownerSess -Body '{"name":"Fresh Webstore"}'
$intKeyId = $intKeyResp.Body.client.keyId
$intSecret = $intKeyResp.Body.secret
Assert-Step "Owner creates integration API key" ($intKeyResp.Status -eq 201 -and -not [string]::IsNullOrWhiteSpace($intSecret))

$webExtId = "FRESH-WEB-" + ([guid]::NewGuid().ToString("N").Substring(0, 8))
$webOrderBody = @{
    externalOrderId = $webExtId
    customerName    = "Fresh Online Buyer"
    phone           = "01755551234"
    address         = "Mirpur Road, Dhaka"
    district        = "Dhaka"
    lines           = @(@{ sku = "FR-002-NVY"; quantity = 1; unitPrice = "1200.00" })
    shippingFee     = "60.00"
    discountTotal   = "0.00"
    total           = "1260.00"
    paymentMode     = "ADVANCE_COD"
    advanceAmount   = "200.00"
    codAmount       = "1060.00"
} | ConvertTo-Json -Depth 5 -Compress

$webHeaders = Sign-IntegrationHeaders $intKeyId $intSecret $webOrderBody
$webOrderResp = Invoke-ApiJson -Method "Post" -Url "$base/integration/v1/orders" -Headers $webHeaders -Body $webOrderBody
$intSecret = $null
Assert-Step "Signed website order accepted (201 PENDING_CONFIRMATION)" ($webOrderResp.Status -eq 201 -and $webOrderResp.Body.status -eq "PENDING_CONFIRMATION")
$webOrderId = $webOrderResp.Body.orderId

$webConfirm = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$webOrderId/confirm" -Session $ownerSess -Body (@{
    fulfillmentLocationId = $whId
    note                  = "Fresh confirm reserving WH1 stock"
} | ConvertTo-Json -Compress)
$availAfter = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/orders/availability?sku=FR-002-NVY" -Session $ownerSess
$whAvailRow = @($availAfter.Body.items[0].locations) | Where-Object { $_.locationId -eq $whId } | Select-Object -First 1
Assert-Step "Owner confirms website order and reserves warehouse stock" (
    $webConfirm.Status -eq 200 -and $webConfirm.Body.status -eq "CONFIRMED" -and
    [int]$whAvailRow.reserved -eq 1
)

# Record and verify the 200.00 advance payment so overview Cash Received is distinct from Net Sales
$advPay = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/orders/$webOrderId/payments" -Session $ownerSess -Body '{"method":"BKASH","amount":"200.00","reference":"FRESHADV01","payerNote":"Fresh website advance"}'
$advVer = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/payments/$($advPay.Body.id)/verify" -Session $ownerSess -Body '{"decision":"VERIFIED","confirmedAmount":"200.00","evidence":"Verified bKash advance"}'
Assert-Step "Verified advance payment separates cashReceived from netSales" ($advPay.Status -eq 201 -and $advVer.Status -eq 200)

# 9. Set a cost schedule and read overview (netSales != 0 and all 4 KPIs distinct)
$costCats = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/costs/categories" -Session $ownerSess
$rentCat = @($costCats.Body) | Where-Object { $_.code -eq "RENT" } | Select-Object -First 1
$curMonth = (Get-Date).ToString("yyyy-MM")
$schedResp = Invoke-ApiJson -Method "Post" -Url "$base/api/v1/costs/schedules" -Session $ownerSess -Body (@{
    locationId     = $br1Id
    categoryId     = $rentCat.id
    effectiveMonth = $curMonth
    amount         = 3000.00
    note           = "Fresh BR1 monthly rent"
} | ConvertTo-Json -Compress)
Assert-Step "Set recurring monthly cost schedule" ($schedResp.Status -eq 201)

$ovResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/overview?preset=TODAY" -Session $ownerSess
$k = $ovResp.Body.kpis
$netSales = [decimal]$k.netSales.current
$grossProfit = [decimal]$k.grossProfit.current
$opProfit = [decimal]$k.operatingProfit.current
$cashRecv = [decimal]$k.cashReceived.current
$fourDistinct = (@($netSales, $grossProfit, $opProfit, $cashRecv) | Select-Object -Unique).Count -eq 4
Assert-Step "Overview TODAY netSales!=0 and 4 KPI numbers distinct" (
    $ovResp.Status -eq 200 -and $netSales -gt 0 -and $fourDistinct
) "(netSales=$netSales gross=$grossProfit opProfit=$opProfit cash=$cashRecv)"

# 10. Download profit.csv and confirm header + data rows
$csvResp = Invoke-ApiJson -Method "Get" -Url "$base/api/v1/reports/profit.csv?preset=TODAY" -Session $ownerSess
$csvLinesOut = @($csvResp.Raw -split "`r?`n" | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
Assert-Step "Download profit.csv has header and rows" (
    $csvResp.Status -eq 200 -and
    $csvLinesOut[0].Contains("Section,Location,Line") -and
    $csvLinesOut.Count -ge 6
)

# 11. Read Action Center + all report/dashboard endpoints cleanly
$dashPaths = @(
    "/api/v1/action-center"
    "/api/v1/reports/profit-loss?preset=TODAY"
    "/api/v1/reports/branches?preset=TODAY"
    "/api/v1/reports/products?preset=TODAY"
    "/api/v1/reports/staff?preset=TODAY"
    "/api/v1/reports/stock?preset=TODAY"
    "/api/v1/reports/debts"
    "/api/v1/reports/investment?preset=TODAY"
    "/api/v1/reports/orders-performance?preset=TODAY"
    "/api/v1/reports/definitions"
)
$allClean = $true
$failedDash = ""
foreach ($p in $dashPaths) {
    $r = Invoke-ApiJson -Method "Get" -Url "$base$p" -Session $ownerSess
    if ($r.Status -ne 200 -or $r.Raw -match "\bNaN\b|\bInfinity\b") {
        $allClean = $false
        $failedDash = "$p -> $($r.Status)"
        break
    }
}
Assert-Step "Action Center and all dashboard/report endpoints return 200 with zero errors" $allClean $failedDash

Write-Host ""
Write-Host ("ALL {0} FRESH-START SMOKE CHECKS PASSED." -f $passed) -ForegroundColor Cyan
exit 0
