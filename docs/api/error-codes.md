# Error codes

Machine-readable `code` values defined by the backend. See [API conventions](api-conventions.md)
for `ErrorResponse`. Clients should branch on `code` and HTTP status, not exact
human-readable messages.

This catalog includes declared payment/refund errors whose handlers are still
placeholders. A defined code does not imply a completed operation; see
[Payment API implementation status](modules/payment-api.md#implementation-status).
The SSE stream and messaging admin endpoints have response exceptions documented
in their respective references.

| HTTP status | Error code | Meaning |
| --- | --- | --- |
| 400 | `ADMIN_PERMISSIONS_INSUFFICIENT` | ADMIN role must retain all required permissions |
| 400 | `CANNOT_MODIFY_SELF` | You cannot perform this action on your own account |
| 400 | `DUPLICATE_OPERATING_DAY` | Each day can appear only once |
| 400 | `FULL_NAME_BLANK` | Full name cannot be blank |
| 400 | `INVALID_BOOKING_PAGINATION` | Page must be non-negative and size must be between 1 and 100 |
| 400 | `INVALID_BOOKING_SLOTS` | Selected slots are invalid, overlapping, or not in the future |
| 400 | `INVALID_CLOSURE_TIME` | Closure start time must precede end time and times must use whole minutes |
| 400 | `INVALID_COURT_IMAGE` | Upload a valid PNG or JPEG image, at most 6000 pixels per side and 20 million pixels |
| 400 | `INVALID_COURT_SEARCH_FILTER` | Date is required for time or price filters; provide both startTime and endTime in whole minutes, start before end, and a non-negative ordered price range |
| 400 | `INVALID_CURRENT_PASSWORD` | Current password is incorrect |
| 400 | `INVALID_NOTIFICATION_PAGINATION` | Page must be non-negative and size must be between 1 and 100 |
| 400 | `INVALID_OPERATING_HOURS` | Opening time must precede closing time, times must use whole minutes, and at least one slot must fit |
| 400 | `INVALID_PAGINATION` | Page must be non-negative and size must be between 1 and 100 |
| 400 | `INVALID_PARAMETER` | Query or path parameter has the wrong type |
| 400 | `INVALID_PAYMENT_DATE_RANGE` | Start time must not be after end time |
| 400 | `INVALID_PAYMENT_PAGINATION` | Page must be non-negative and size must be between 1 and 100 |
| 400 | `INVALID_PRICE_RULE_TIME` | Start time must precede end time and times must use whole minutes |
| 400 | `MALFORMED_JSON` | Request body is not valid JSON or cannot be parsed |
| 400 | `MISSING_HEADER` | Required request header is missing (e.g. Idempotency-Key) |
| 400 | `MISSING_PARAMETER` | Required query parameter is missing |
| 400 | `NO_FIELDS_TO_UPDATE` | At least one field must be provided |
| 400 | `OTP_INVALID` | Verification code is incorrect |
| 400 | `OTP_NOT_FOUND` | Verification code is missing or has expired |
| 400 | `PASSWORD_REUSED` | New password must differ from the current one |
| 400 | `PAYMENT_AMOUNT_INVALID` | Payment amount must be positive whole dong |
| 400 | `PAYMENT_CURRENCY_NOT_SUPPORTED` | Only VND payments are supported |
| 400 | `PAYMENT_METHOD_NOT_SUPPORTED` | Payment method is not supported |
| 400 | `PERMISSION_NOT_FOUND` | One or more permissions do not exist |
| 400 | `PRICE_RULE_OVERLAP` | Price intervals must not overlap within the same day |
| 400 | `REFUND_EVIDENCE_INVALID` | Refund evidence is not a valid accessible upload |
| 400 | `ROLE_NOT_FOUND` | One or more roles do not exist |
| 400 | `ROLE_PERMISSION_CHANGE_MISMATCH` | Permission codes do not match the pending change request |
| 400 | `ROLE_PERMISSION_CHANGE_PENDING_NOT_FOUND` | No pending role permission change was found or it has expired |
| 400 | `SEPAY_IPN_INVALID` | IPN payload is invalid |
| 400 | `SPORT_NOT_FOUND` | Sport does not exist |
| 400 | `UPLOAD_INVALID` | Invalid image or upload metadata |
| 400 | `VALIDATION_FAILED` | Request validation failed; see `fieldErrors` |
| 400 | `VERIFICATION_TOKEN_INVALID` | Verification link is invalid or has expired |
| 401 | `AUTHENTICATION_REQUIRED` | Authentication is required |
| 401 | `INVALID_CREDENTIALS` | Email or password is incorrect |
| 401 | `REFRESH_TOKEN_REUSED` | Refresh token was already used; all sessions were revoked |
| 401 | `SEPAY_IPN_UNAUTHORIZED` | IPN authentication failed |
| 401 | `TOKEN_INVALID` | Token is invalid or has expired |
| 401 | `TOKEN_REVOKED` | Token has been revoked; sign in again |
| 403 | `ACCESS_DENIED` | You do not have permission to perform this action |
| 403 | `ACCOUNT_DISABLED` | Account is disabled |
| 403 | `ACCOUNT_LOCKED` | Account is locked |
| 403 | `ACCOUNT_NOT_VERIFIED` | Account has not been activated yet |
| 403 | `BOOKING_ACCESS_DENIED` | You cannot manage this booking |
| 403 | `COURT_ACCESS_DENIED` | You do not own this court |
| 403 | `PAYMENT_ACCESS_DENIED` | You cannot manage this payment |
| 403 | `REFUND_ACCESS_DENIED` | You cannot manage this refund |
| 403 | `ROLE_PERMISSION_CHANGE_NOT_ALLOWED` | Permissions for this role cannot be changed |
| 404 | `BOOKING_NOT_FOUND` | Booking does not exist or is not accessible to the current user |
| 404 | `COURT_CLOSURE_NOT_FOUND` | Court closure does not exist |
| 404 | `COURT_IMAGE_NOT_FOUND` | Court image does not exist |
| 404 | `COURT_NOT_FOUND` | Court does not exist |
| 404 | `NOTIFICATION_NOT_FOUND` | Notification does not exist or does not belong to the current user |
| 404 | `PAYMENT_ATTEMPT_NOT_FOUND` | Payment attempt does not exist |
| 404 | `PAYMENT_NOT_FOUND` | Payment does not exist |
| 404 | `PAYMENT_TRANSACTION_NOT_FOUND` | Payment transaction does not exist |
| 404 | `REFUND_NOT_FOUND` | Refund does not exist |
| 404 | `RESOURCE_NOT_FOUND` | No API resource exists for the requested path |
| 404 | `REVIEW_NOT_FOUND` | Review or court not found |
| 404 | `UPLOAD_NOT_FOUND` | Upload does not exist |
| 404 | `USER_NOT_FOUND` | User not found |
| 405 | `METHOD_NOT_ALLOWED` | HTTP method is not supported for this endpoint |
| 409 | `ACCOUNT_ALREADY_VERIFIED` | Account has already been verified |
| 409 | `BOOKING_ALREADY_STARTED` | The first slot has started and the booking can no longer be cancelled |
| 409 | `BOOKING_CANCELLATION_NOT_ALLOWED` | Booking is already cancelled, expired, or completed |
| 409 | `BOOKING_COMPLETION_NOT_ALLOWED` | Only confirmed bookings whose slots have ended can be completed |
| 409 | `BOOKING_NOT_REVIEWABLE` | A completed booking at this court is required |
| 409 | `BOOKING_PAYMENT_NOT_ALLOWED` | Booking is not open for payment |
| 409 | `BOOKING_SLOT_NOT_BOOKABLE` | Selected slot is not configured, priced, or open |
| 409 | `BOOKING_SLOT_UNAVAILABLE` | Selected slot is occupied or currently locked by another booking request |
| 409 | `COURT_CLOSURE_BOOKING_CONFLICT` | The requested closure overlaps a held slot, a pending payment or a confirmed reservation |
| 409 | `COURT_CLOSURE_OVERLAP` | This interval overlaps an existing court closure |
| 409 | `COURT_IMAGE_LIMIT` | A court can have at most 10 images |
| 409 | `COURT_PUBLISH_NOT_ALLOWED` | Only draft courts can be published |
| 409 | `DATA_CONFLICT` | A database conflict occurred |
| 409 | `EMAIL_ALREADY_EXISTS` | Email is already registered |
| 409 | `IDEMPOTENCY_KEY_REUSED` | Key was previously used for a different booking selection |
| 409 | `IDEMPOTENCY_REQUEST_IN_PROGRESS` | Another request with the same key is still being processed |
| 409 | `OPTIMISTIC_LOCK_CONFLICT` | Resource was modified by another request; reload and retry |
| 409 | `PAYMENT_ALREADY_SUCCEEDED` | Payment has already succeeded |
| 409 | `PAYMENT_AMOUNT_MISMATCH` | Transaction amount does not match the payment |
| 409 | `PAYMENT_ATTEMPT_IN_PROGRESS` | Another payment attempt is still active |
| 409 | `PAYMENT_BOOKING_CHANGED` | Booking price, currency or deadline no longer matches the payment |
| 409 | `PAYMENT_BOOKING_NOT_PAYABLE` | Booking is not eligible for payment |
| 409 | `PAYMENT_CHECKOUT_NOT_ALLOWED` | Checkout is not allowed in the current state |
| 409 | `PAYMENT_CURRENCY_MISMATCH` | Transaction currency does not match the payment |
| 409 | `PAYMENT_EXPIRED` | Payment deadline has expired |
| 409 | `PAYMENT_IDEMPOTENCY_KEY_REUSED` | Idempotency key was used with a different request |
| 409 | `PAYMENT_IDEMPOTENCY_REQUEST_IN_PROGRESS` | A request with this idempotency key is in progress |
| 409 | `PAYMENT_OUTCOME_UNKNOWN` | Payment outcome must be reconciled before continuing |
| 409 | `PAYMENT_RECONCILIATION_IN_PROGRESS` | Payment reconciliation is already in progress |
| 409 | `PAYMENT_TRANSACTION_NOT_APPLICABLE` | Transaction cannot settle this payment |
| 409 | `REFUND_AMOUNT_EXCEEDED` | Refund exceeds the remaining refundable amount |
| 409 | `REFUND_CANCELLATION_NOT_ALLOWED` | Refund cannot be cancelled in its current state |
| 409 | `REFUND_COMPLETION_NOT_ALLOWED` | Refund cannot complete in its current state |
| 409 | `REFUND_PROCESSING_NOT_ALLOWED` | Refund cannot enter processing in its current state |
| 409 | `REFUND_REJECTION_NOT_ALLOWED` | Refund cannot be rejected in its current state |
| 409 | `REFUND_TRANSACTION_NOT_ELIGIBLE` | Transaction is not eligible for a refund |
| 409 | `REVIEW_ALREADY_EXISTS` | This booking already has a review |
| 409 | `REVIEW_CONFLICT` | Review changed; reload before editing |
| 409 | `SEPAY_IPN_CONFLICT` | IPN identity conflicts with an existing notification |
| 409 | `UPLOAD_CHANGED` | Object changed during verification; retry completion |
| 409 | `UPLOAD_EXPIRED` | Upload expired; start a new upload |
| 409 | `UPLOAD_NOT_READY` | Upload has not been verified or is already attached |
| 409 | `USER_ALREADY_DISABLED` | Account is already disabled |
| 409 | `USER_ALREADY_LOCKED` | Account is already locked |
| 409 | `USER_NOT_LOCKED` | Account is not locked |
| 413 | `COURT_IMAGE_TOO_LARGE` | Image must not exceed 5 MiB |
| 413 | `UPLOAD_TOO_LARGE` | Image exceeds the permitted size |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Request content type is not supported |
| 429 | `NOTIFICATION_STREAM_LIMIT` | Per-user or total local SSE connection limit reached |
| 429 | `OTP_TOO_MANY_ATTEMPTS` | Too many incorrect OTP attempts; request a new code |
| 429 | `TOO_MANY_REQUESTS` | Too many requests; try again later |
| 429 | `UPLOAD_LIMIT` | Too many unfinished uploads; retry later |
| 500 | `COURT_IMAGE_STORAGE_ERROR` | Image storage is temporarily unavailable |
| 500 | `INTERNAL_ERROR` | Unexpected server error |
| 502 | `SEPAY_GATEWAY_REQUEST_FAILED` | Payment gateway request failed |
| 502 | `LLM_UPSTREAM_ERROR` | The AI provider request failed |
| 502 | `LLM_TOOL_LIMIT` | The assistant could not complete within the tool-call limit |
| 502 | `LLM_INVALID_RESPONSE` | The AI provider did not return a usable response |
| 503 | `ASYNC_REQUEST_TIMEOUT` | Async request timed out before the response was committed; an already-started SSE stream closes without a JSON body |
| 503 | `LLM_UNAVAILABLE` | LLM is not enabled |
| 503 | `NOTIFICATION_STREAM_UNAVAILABLE` | SSE stream cannot be opened or sender capacity is unavailable |
| 503 | `SEPAY_GATEWAY_NOT_CONFIGURED` | Payment gateway is not configured |
| 503 | `SEPAY_GATEWAY_UNAVAILABLE` | Payment gateway is temporarily unavailable |
| 503 | `UPLOAD_UNAVAILABLE` | Object storage is not configured or is unavailable |
