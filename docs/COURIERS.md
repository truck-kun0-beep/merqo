# Couriers

The two couriers Merqo ships with: **Pathao Courier** and **Steadfast Courier**.
This file is the record of what the official documentation of the two couriers
says, so that the adapters in `backend/src/main/java/com/merqo/shipping/adapter/`
are written from the documentation and never from memory.

- Documentation read: **29 November 2026**.
- Rule from the project brief: *"Never guess external APIs. For Pathao,
  Steadfast, bKash and Nagad, read the official documentation."* Every endpoint,
  every field and every status string below was read from the sources listed in
  this file.

---

## 1. Pathao Courier

### 1.1 Where the documentation lives

| What | Where | How it was read |
| --- | --- | --- |
| Developer API documentation (the official one) | `https://courier.pathao.com/docs` | The page is a single page application, so the documentation itself lives in the JavaScript bundle `https://courier.pathao.com/assets/index-Bh2LTosM.js`. The bundle was downloaded and the API chapters were read out of it. |
| Merchant portal (the same documentation, rendered) | `https://merchant.pathao.com/docs` | The same bundle is served here. |
| Public sandbox host | `https://courier-api-sandbox.pathao.com` | The base URL of the sandbox, as published in the documentation. |
| Live host | `https://api-hermes.pathao.com` | The base URL of the production environment, as published in the documentation ("This url will be used for Live/Production environment and not changeable by merchant but changeable by Pathao in future"). |

**Important:** the older `/alphabet/v1/**` paths that are mentioned in some
third-party blog posts return `404` today. The current official API is the
`/aladdin/api/v1/**` family below. The probe of the old paths is kept in
`logs/pathao-chunks.log` as the evidence.

### 1.2 Authentication

`POST <base_url>/aladdin/api/v1/issue-token`

Request headers: `accept: application/json`, `content-type: application/json`.

Request body (all fields required):

| Field | Meaning |
| --- | --- |
| `client_id` | System generated client id. |
| `client_secret` | System generated client secret. |
| `username` | The merchant email that was used at signup. |
| `password` | The merchant password. |
| `grant_type` | `password` for a first token, `refresh_token` to renew one. |

Success answer, HTTP 200:

```json
{
  "access_token": "<access_token>",
  "refresh_token": "<refresh_token>",
  "token_type": "Bearer",
  "expires_in": "<timestamp>"
}
```

Failed answer, HTTP 400:

```json
{
  "message": "The user credentials were incorrect.",
  "type": "error",
  "code": 400
}
```

Every other call carries the token as `Authorization: Bearer <access_token>`.

The sandbox credentials that the documentation publishes are the ones the
Merqo test suite uses for the fake server, never a live account.

### 1.3 The endpoints Merqo uses

| Purpose | Method | Path |
| --- | --- | --- |
| Issue a token | `POST` | `/aladdin/api/v1/issue-token` |
| Create a parcel | `POST` | `/aladdin/api/v1/orders` |
| Create parcels in bulk | `POST` | `/aladdin/api/v1/orders/bulk` |
| Read a parcel | `GET` | `/aladdin/api/v1/orders/{consignment_id}/info` |
| Create a store (the pickup point) | `POST` | `/aladdin/api/v1/stores` |
| List the stores | `GET` | `/aladdin/api/v1/stores` |
| List the cities | `GET` | `/aladdin/api/v1/city-list` |
| List the zones of a city | `GET` | `/aladdin/api/v1/cities/{city_id}/zone-list` |
| List the areas of a zone | `GET` | `/aladdin/api/v1/zones/{zone_id}/area-list` |
| Price calculation | `POST` | `/aladdin/api/v1/merchant/price-plan` |

### 1.4 Creating a parcel

`POST /aladdin/api/v1/orders`

| Body field | Type | Meaning |
| --- | --- | --- |
| `store_id` | int | Required. The store id of the pickup point. |
| `merchant_order_id` | string | Optional. The reference of the merchant. Merqo sends the order number here. |
| `recipient_name` | string | Required. |
| `recipient_phone` | string | Required. |
| `recipient_address` | string | Required, minimum length 10. |
| `recipient_city` | int | Required. A city id of the city list. |
| `recipient_zone` | int | Required. A zone id of the zone list. |
| `recipient_area` | int | Optional. An area id of the area list. |
| `delivery_type` | int | Required. `48` for normal delivery, `12` for on demand delivery. |
| `item_type` | int | Required. `1` for a document, `2` for a parcel. |
| `special_instruction` | string | Optional. The note for the rider. |
| `item_description` | string | Optional. The summary of the goods. |
| `item_quantity` | int | Optional. |
| `item_weight` | float | Required. Between `0.5` and `10.0` kilogram. |
| `amount_to_collect` | int | Required. The cash to collect. `0` when the order is not cash on delivery. |

Success answer, HTTP 200:

```json
{
  "message": "Order Created Successfully",
  "type": "success",
  "code": 200,
  "data": {
    "consignment_id": "<consignment_id>",
    "merchant_order_id": "<merchant_order_id>",
    "order_status": "Pending",
    "delivery_fee": "<delivery_fee>"
  }
}
```

Failed answer, HTTP 422: the `errors` object names every field that was wrong,
for example `store_id: ["The store field is required"]`.

**Reading a parcel:** `GET /aladdin/api/v1/orders/{consignment_id}/info` answers
with `data.order_status`, `data.order_status_slug`, `data.updated_at` and
`data.invoice_id`. A wrong id answers with HTTP 404 and
`{"message":"Invalid order id"}`.

**Cancelling a parcel:** the official documentation has no cancel endpoint.
A parcel that has to be stopped is therefore cancelled by the staff in the
Pathao merchant portal, and Merqo records the cancellation itself. The
adapter therefore reports `supportsCancel() == false` for Pathao.

### 1.5 The location directory

The three calls answer with `data.data`, an array of objects:

- `GET /aladdin/api/v1/city-list` → `{ "city_id": 1, "city_name": "Dhaka" }`
- `GET /aladdin/api/v1/cities/{city_id}/zone-list` → `{ "zone_id": 482, "zone_name": "Adabor" }`
- `GET /aladdin/api/v1/zones/{zone_id}/area-list` → `{ "area_id": 1, "area_name": "Adabor Road - 01", "home_delivery_available": true, "pickup_available": true }`

This is why Pathao is the courier that needs city, zone and area identifiers.

### 1.6 The status vocabulary

The official documentation lists the statuses that the webhook reports. The
column on the right is the internal status of Merqo.

| Official slug | Merqo status |
| --- | --- |
| `Order_Created` | `BOOKED` |
| `Order_Updated` | `BOOKED` |
| `Pickup_Requested` | `PICKUP_PENDING` |
| `Assigned_for_Pickup` | `PICKUP_PENDING` |
| `Picked` | `PICKED_UP` |
| `Pickup_Failed` | `PICKUP_PENDING` |
| `Pickup_Cancelled` | `CANCELLED` |
| `At_the_Sorting_HUB` | `IN_TRANSIT` |
| `In_Transit` | `IN_TRANSIT` |
| `Received_at_Last_Mile_HUB` | `IN_TRANSIT` |
| `Assigned_for_Delivery` | `OUT_FOR_DELIVERY` |
| `Delivered` | `DELIVERED` |
| `Partial_Delivery` | `PARTIAL_DELIVERED` |
| `Delivery_Failed` | `DELIVERY_FAILED` |
| `On_Hold` | `ON_HOLD` |
| `Return` | `RETURNING` |
| `Return_Id_Created` | `RETURNING` |
| `Return_In_Transit` | `RETURNING` |
| `Returned_to_Merchant` | `RETURNED_TO_SENDER` |
| `paid_return` | `RETURNED_TO_SENDER` |
| `exchange` | `RETURNING` |
| `Payment_Invoice` | `DELIVERED` |
| `store_created` / `store_updated` | `BOOKED` |

The webhook payload carries `consignment_id`, `merchant_order_id`,
`order_status` (the readable text), `order_status_slug` (the slug above),
`updated_at` (GMT/UTC+6), `reason`, `delivery_fee` and `total_fee`. A partial
payment additionally carries `collected_amount`.

---

## 2. Steadfast Courier

### 2.1 Where the documentation lives

| What | Where |
| --- | --- |
| Official API documentation (Postman collection published by Steadfast) | `https://documenter.gw.postman.com/view/26211192/2sAYJ1mhpk` |
| The collection itself (the machine readable form of the same page) | `https://documenter.gw.postman.com/api/collections/26211192/2sAYJ1mhpk?segregateAuth=true&versionTag=latest` |
| The merchant site | `https://www.steadfast.com.bd/business` |
| The public tracking page | `https://www.steadfast.com.bd/tracking` |
| API host | `https://portal.packzy.com` |

The collection is published by Steadfast itself: the owner is the Steadfast
Postman team (`"name":"SteadFast API Documentation"`, published on
`2024-12-26`). It is the official documentation of the API.

### 2.2 Authentication

There is no token. Every call carries two headers:

```
api-key: <your api key>
secret-key: <your secret key>
```

The keys come from the Steadfast merchant dashboard. Merqo reads them from the
environment (`PATHAO_*` and `STEADFAST_*` variables, see `.env.example`), never
from the database and never from the browser.

### 2.3 The endpoints Merqo uses

| Purpose | Method | Path |
| --- | --- | --- |
| Create a parcel | `POST` | `/api/v1/create_order` |
| Create parcels in bulk | `POST` | `/api/v1/create_order/bulk-order` |
| Read the status of a parcel | `GET` | `/api/v1/status_by_cid/{consignment_id}` |
| Read the tracking history of an invoice | `GET` | `/api/v1/trackings_by_invoice/{invoice}` |
| Balance of the merchant account | `GET` | `/api/v1/get_balance` |
| Create a return request | `POST` | `/api/v1/create_return_request` |
| List the return requests | `GET` | `/api/v1/get_return_requests` |
| Read one return request | `GET` | `/api/v1/get_return_request/{id}` |
| Payouts | `GET` | `/api/v1/payments` |
| Police stations | `GET` | `/api/v1/police_stations` |
| Delivery risk check of a phone number | `GET` | `/api/v1/fraud_check/{phone}` |
| Pickup request | `POST` | `/api/v1/create_pickup_request` |

The API host accepts about 1000 to 2000 calls per minute
(`X-RateLimit-Limit`).

### 2.4 Creating a parcel

`POST /api/v1/create_order`

| Body field | Type | Meaning |
| --- | --- | --- |
| `invoice` | string | Required. The reference of the merchant. Merqo sends the order number here. |
| `recipient_name` | string | Required. |
| `recipient_phone` | string | Required. |
| `recipient_address` | string | Required. The plain address; there is no city, zone or area id. |
| `recipient_email` | string | Optional. |
| `alternative_phone` | string | Optional. |
| `item_description` | string | Optional. The summary of the goods. |
| `cod_amount` | string | Required. The cash to collect. |
| `note` | string | Optional. The note for the rider. |

Success answer, HTTP 200:

```json
{
  "status": 200,
  "message": "Consignment has been created successfully.",
  "consignment": {
    "consignment_id": 131822154,
    "invoice": "1315152",
    "tracking_code": "7DB724A65D4",
    "recipient_name": "Badrul Hasan Sajib",
    "recipient_phone": "+8801309055966",
    "recipient_address": "Dhanmondi, Zigatola",
    "cod_amount": 3010,
    "status": "in_review",
    "note": "...",
    "created_at": "2025-03-13T07:21:23.000000Z",
    "updated_at": "2025-03-13T07:21:23.000000Z"
  }
}
```

A reference that was already used is refused with
`"error": "[\"THIS_INVOICE_ALREADY_EXISTS\"]"` and a `null` consignment id.
That is why Merqo sends the order number as the invoice: a repeated booking can
be found again instead of creating a second parcel.

**Reading a parcel:** `GET /api/v1/status_by_cid/{consignment_id}` answers with

```json
{ "status": 200, "delivery_status": "partial_delivered" }
```

**Cancelling a parcel:** the official collection has no cancel endpoint
either. A parcel that has to be stopped is cancelled by the staff in the
Steadfast dashboard, and Merqo records the cancellation itself. The adapter
therefore reports `supportsCancel() == false` for Steadfast.

### 2.5 The status vocabulary

The values that the official collection shows in `status` of a consignment and
in `delivery_status` of the status call:

| Official value | Merqo status |
| --- | --- |
| `in_review` | `BOOKED` |
| `pending` | `IN_TRANSIT` |
| `delivered` | `DELIVERED` |
| `partial_delivered` | `PARTIAL_DELIVERED` |
| `cancelled` | `CANCELLED` |
| `returned` | `RETURNED_TO_SENDER` |
| `hold` | `ON_HOLD` |
| `pickup` | `PICKUP_PENDING` |
| `in_transit` | `IN_TRANSIT` |
| `shipped` | `IN_TRANSIT` |
| `warehouse` | `BOOKED` |
| `approval_pending` | `UNKNOWN` |
| `success` | `UNKNOWN` |

The tracking history of an invoice (`GET /api/v1/trackings_by_invoice/{invoice}`)
answers with a `tracking` array. Every entry carries a `tracking_type` number
and a readable `text`:

| `tracking_type` | Meaning | Merqo status |
| --- | --- | --- |
| `1` | The consignment was created by the sender. | `BOOKED` |
| `6` | A field of the consignment was changed. | unchanged |
| `9` | The status of the consignment was changed to `Cancelled`. | `CANCELLED` |
| `10` | The status of the consignment was changed to `Pending`. | `IN_TRANSIT` |
| `20` | The consignment was resent. | unchanged |

**Known gap:** the official collection does not publish the full list of the
delivery statuses of the dashboard. The values above are the ones the official
collection shows. A status that Merqo does not know becomes `UNKNOWN`, which
raises a review flag instead of breaking the tracking loop, so a status that
Steadfast adds later never loses a parcel.

---

## 3. What Merqo does with all of this

### 3.1 The status tables are still provisional

**PROVISIONAL: verify in slice K on those tables.**

The two status tables of the code base were written in slice A, before the official
documentation had been read in full. They therefore carry strings that were guessed,
not read. Slice K replaces both tables with the documented strings:

- `PathaoStatusMapper` currently holds readable names such as `Pending`, `Picked` and
  `Out for Delivery`. The official Pathao statuses are the webhook slugs listed in
  section 1.6 (`Order_Created`, `Pickup_Requested`, `Picked`, `At_the_Sorting_HUB`,
  `Assigned_for_Delivery`, `Partial_Delivery`, `Delivery_Failed`, `Return`,
  `Returned_to_Merchant` and their siblings). The table must be replaced with those
  slugs.
- `SteadfastStatusMapper` currently holds readable names such as `pending` and
  `delivered_approval_pending`. The official Steadfast values are the ones of section
  2.5 (`in_review`, `pending`, `delivered`, `partial_delivered`, `cancelled`,
  `returned`, `hold`, `pickup`, `in_transit`, `shipped`, `warehouse`,
  `approval_pending`, `success`). The table must be replaced with those values.

Until slice K is done, the tables are only good enough to keep the tracking loop
running: an unknown raw status becomes `UNKNOWN` and raises a review flag instead of
breaking anything. The unit tests that assert the current tables are corrected
together with the tables themselves in slice K.

### 3.2 The rules

| Question | Answer |
| --- | --- |
| Which courier is used? | `COURIER_MODE=mock` (the simulator), `pathao` or `steadfast`. |
| How is the adapter chosen? | `CourierProviderRegistry` holds one provider per courier and hands out the right one. |
| What happens when a courier has no credentials? | The provider answers `isConfigured() == false` and the booking is refused with `COURIER_NOT_CONFIGURED`. The application still starts. |
| How is a status translated? | `PathaoStatusMapper` and `SteadfastStatusMapper` hold the tables of this document. An unknown status becomes `UNKNOWN`, never an exception. |
| How is a failed call classified? | A refused request becomes `CourierRejectedException` (`COURIER_REJECTED`), a wrong key becomes `CourierAuthException` (`COURIER_AUTH_FAILED`), and a timeout or a server error becomes `CourierUnavailableException` (`COURIER_UNAVAILABLE`). Only the last one may have an unknown outcome, so only it starts the lookup-with-the-courier flow. |
| May a parcel be cancelled through the API? | No. Neither courier has a cancel call in its official documentation, so `supportsCancel()` is `false` for both and the staff cancel in the courier dashboard. |
| Are the live adapters written? | **No.** In slice B1 both live entries of the registry are stub adapters. They report `isConfigured() == false`, refuse every call with `COURIER_NOT_CONFIGURED` and never fail the startup. Slice K writes them. |

---

## 4. The evidence that was kept

The raw pages, the JavaScript bundles and the probes are in the `logs/`
folder of the repository:

| File | What it holds |
| --- | --- |
| `logs/pathao-chunks/assets_developer-api-BvBQ1Umv.js` | The official Pathao API documentation bundle. |
| `logs/pathao-doc-extract.log` | The Pathao chapters, the request URLs and the parameter lists. |
| `logs/pathao-order-doc.log` | The Pathao create-order, read-order and store chapters. |
| `logs/pathao-locations-doc.log` | The Pathao city, zone and area chapters. |
| `logs/pathao-token-doc.log` | The Pathao token chapter. |
| `logs/pathao-chunks.log` | The probe that shows that the old `/alphabet/v1/**` paths answer with `404`. |
| `logs/sf-documenter-collection.json` | The official Steadfast API collection. |
| `logs/sf-postman-full.txt` | The Steadfast requests and answers, readable. |
| `logs/sf-bodies.log` | The Steadfast answers with their status values. |
| `logs/sf-tracking-by-invoice.log` | The Steadfast tracking history with its `tracking_type` numbers. |
| `logs/sf-doc-collection.log` | The list of the Steadfast endpoints. |

Nothing in `logs/` holds a live merchant key. The Pathao sandbox credentials
that the documentation publishes are public test credentials, and the Steadfast
keys in the collection are the placeholder values of the documentation
(`"Your API Key Here"`).
