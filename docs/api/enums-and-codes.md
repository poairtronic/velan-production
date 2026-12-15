# Velan Production — Enums, Statuses, Error Codes & Permission Codes

**Generated:** 2026-12-15  
**Source of Truth:** Compiled Java types in `backend/src/main/java/com/velan/production/**`, `ErrorCode`, `PermissionCatalog`, and Flyway `V014`–`V059`.

## 1. Error Codes (`shared.error.ErrorCode`)

Returned inside `ErrorResponse(status, code, message, fieldErrors[], correlationId, timestamp)`:

| Error Code | HTTP Status | Meaning |
|---|---|---|
| `ERR_VALIDATION` | `400 / 413` | Validation failure, missing header/param, malformed JSON, or upload limit exceeded |
| `ERR_UNAUTHORIZED` | `401` | Missing, expired, or invalid JWT, or invalid login credentials |
| `ERR_FORBIDDEN` | `403` | Authenticated user lacks required permission/role |
| `ERR_PASSWORD_CHANGE_REQUIRED` | `403` | PasswordChangeGateFilter blocks endpoints until POST /api/v1/auth/change-password |
| `ERR_NOT_FOUND` | `404` | Target resource or ID does not exist |
| `ERR_CONFLICT` | `409` | Duplicate code/name, optimistic lock mismatch, invalid state transition, or idempotency conflict |
| `ERR_BUSINESS_RULE` | `422` | Domain business rule violation (cap exceeded, material blocked, invalid sequence/reason) |
| `ERR_IDEMPOTENCY` | `409 / 400` | Idempotency key violation or in-flight request conflict |
| `ERR_UNSUPPORTED` | `405 / 415` | HTTP method or media type not supported |
| `ERR_RATE_LIMITED` | `429` | Login rate limit exceeded (see Retry-After header) |
| `ERR_INTERNAL` | `500` | Unexpected internal server error |
| `ERR_UNAVAILABLE` | `503` | External integration or storage port disabled/unavailable |

## 2. Permission Codes & Modules (`PermissionCatalog` — 45 permissions across 14 modules)

| Permission Code | Module | Description |
|---|---|---|
| `VIEW_APP_DATA` | `APP_CORE` | View application workspace data |
| `SC_MANUAL_EXCEL_INTAKE` | `SIZE_CARDS` | Create SCs manually or via Excel import |
| `SC_EDIT` | `SIZE_CARDS` | Edit POs, Size Cards, and Size Card products before production starts |
| `SC_START` | `SIZE_CARDS` | Start production on a Size Card (DRAFT_INTAKE to ACTIVE) |
| `SC_RM_IMPORT` | `SIZE_CARDS` | Import in-progress SCs from RM |
| `SC_STATUS_VIEW` | `SIZE_CARDS` | View SC intake and status |
| `TEMPLATE_VIEW` | `ENGINEERING_MASTER` | View reusable process templates |
| `TEMPLATE_MANAGE` | `ENGINEERING_MASTER` | Create, edit, clone, activate, and apply process templates |
| `TEMPLATE_DEACTIVATE` | `ENGINEERING_MASTER` | Deactivate and reactivate process templates |
| `FLOW_SELECT` | `ENGINEERING_MASTER` | Select process flow per product |
| `MASTER_DATA_VIEW` | `ENGINEERING_MASTER` | Read master data (units, parameters, checklists, operations, machines, vendors) |
| `MASTER_DATA_MANAGE` | `ENGINEERING_MASTER` | Create, update, and deactivate master data |
| `DRAWING_UPLOAD` | `DRAWINGS_TOLERANCE` | Upload drawings and tolerance sheets |
| `DRAWING_REVIEW` | `DRAWINGS_TOLERANCE` | Review uploaded drawings |
| `DRAWING_VIEW` | `DRAWINGS_TOLERANCE` | View active drawings |
| `TOLERANCE_VERIFY` | `DRAWINGS_TOLERANCE` | Verify extracted tolerance values |
| `TOLERANCE_REVIEW` | `DRAWINGS_TOLERANCE` | Review tolerance submissions |
| `TOLERANCE_APPROVE` | `DRAWINGS_TOLERANCE` | Approve tolerance revisions |
| `PLANNING_MANAGE` | `PLANNING` | Manage process planning and daily priority lists |
| `PLANNING_VIEW` | `PLANNING` | View assigned priority queues |
| `WORK_ASSIGN` | `PLANNING` | Assign and reassign work to operators |
| `OPERATION_CONTROL` | `PLANNING` | Add, bypass, resequence, and reopen piece operations with mandatory reason |
| `OPERATION_CONTROL_MANAGE` | `PLANNING` | Manage piece operation routing and waiting queue controls |
| `OPERATOR_MEASUREMENTS_WRITE` | `EXECUTION` | Enter operator measurements in bulk grid |
| `QC_MEASUREMENTS_WRITE` | `QUALITY` | Enter independent blind QC measurements |
| `QC_FLAG_RAISE` | `QUALITY` | Flag out-of-tolerance QC findings |
| `QC_DISPOSITION_DECIDE` | `QUALITY` | Decide QC failure dispositions |
| `REPLACEMENT_PIECE_RELEASE` | `QUALITY` | Manually release replacement pieces |
| `VENDOR_TRACKING_VIEW` | `VENDOR` | View RM vendor DC tracking details |
| `VENDOR_DC_MANAGE` | `VENDOR` | Create and short-close manual vendor DCs |
| `VENDOR_RETURN_TAG` | `VENDOR` | Tag pieces returned from vendor |
| `VENDOR_RETURN_INSPECT` | `VENDOR` | Inspect pieces returned from vendor |
| `MATERIAL_ISSUED_SET_MANUAL` | `MATERIAL` | Manually set material-issued flag |
| `RM_MATERIAL_STATUS_VIEW` | `MATERIAL` | View RM material readiness status |
| `INTEGRATION_STATUS_VIEW` | `INTEGRATION` | View RM and ECR integration status |
| `INTEGRATION_SYNC_MANAGE` | `INTEGRATION` | Trigger manual RM sync and manage integration state |
| `RECONCILIATION_VIEW` | `INTEGRATION` | View reconciliation runs and mismatch items |
| `RECONCILIATION_MANAGE` | `INTEGRATION` | Trigger reconciliation runs and acknowledge mismatch items |
| `REPORTS_VIEW` | `REPORTS_DASHBOARD` | View dashboards and reports |
| `DASHBOARD_VIEW` | `REPORTS_DASHBOARD` | View role-scoped production dashboard |
| `AUDIT_LOGS_VIEW` | `AUDIT` | View security and administrative audit logs |
| `NOTIFICATION_SETTINGS_MANAGE` | `NOTIFICATIONS` | Manage user notification preferences |
| `USER_LIFECYCLE_MANAGE` | `ADMIN_GOVERNANCE` | Manage users, departments, and sections |
| `ROLE_PERMISSION_MANAGE` | `ADMIN_GOVERNANCE` | Manage per-user module and permission overrides |
| `RECORD_CANCEL_DELETE` | `ADMIN_GOVERNANCE` | Cancel or delete production records |

See [role-matrix-diff.md](../verification/role-matrix-diff.md) for the exact 6-role default grant matrix (`V014`–`V059`).

## 3. Domain & API Enums (99 enums)

| Enum | File | Values |
|---|---|---|
| `DashboardSection` | `backend/src/main/java/com/velan/production/dashboard/domain/DashboardSection.java` | `SHOP_FLOOR`, `VENDOR`, `QUALITY`, `SC_PROGRESS`, `OPERATOR_WORK`, `DESIGNER_READINESS` |
| `OperationKind` | `backend/src/main/java/com/velan/production/engineering/internal/domain/OperationKind.java` | `IN_HOUSE`, `QC`, `VENDOR` |
| `ParameterDataType` | `backend/src/main/java/com/velan/production/engineering/internal/domain/ParameterDataType.java` | `NUMERIC`, `TEXT`, `YES_NO`, `SINGLE_SELECT`, `IMAGE`, `SIGNATURE` |
| `ParameterKind` | `backend/src/main/java/com/velan/production/engineering/internal/domain/ParameterKind.java` | `STATIC`, `DYNAMIC` |
| `ProcessTemplateStatus` | `backend/src/main/java/com/velan/production/engineering/internal/domain/ProcessTemplateStatus.java` | `DRAFT`, `ACTIVE`, `INACTIVE` |
| `TemplateApplyOutcome` | `backend/src/main/java/com/velan/production/engineering/internal/domain/TemplateApplyOutcome.java` | `UPDATED`, `SKIPPED`, `FAILED` |
| `TemplateApplyVerdict` | `backend/src/main/java/com/velan/production/engineering/internal/domain/TemplateApplyVerdict.java` | `APPLICABLE`, `SKIPPED` |
| `TemplateNodeType` | `backend/src/main/java/com/velan/production/engineering/internal/domain/TemplateNodeType.java` | `DESIGN`, `QC`, `OPERATION`, `RM` |
| `DailyPriorityStatus` | `backend/src/main/java/com/velan/production/execution/internal/domain/DailyPriorityStatus.java` | `ACTIVE`, `DONE`, `REMOVED`, `AUTO_CLOSED` |
| `DrawingKind` | `backend/src/main/java/com/velan/production/execution/internal/domain/DrawingKind.java` | `SC_DRAWING`, `PRODUCT_DRAWING`, `REVISION_DRAWING` |
| `EvaluationResult` | `backend/src/main/java/com/velan/production/execution/internal/domain/EvaluationResult.java` | `COMPLETED`, `ALREADY_COMPLETED`, `PIECE_NOT_FOUND`, `INELIGIBLE_STATUS`, `NO_REQUIRED_OPERATIONS`, `PENDING_OPERATIONS`, `OPEN_QC_EXCEPTIONS`, `OPEN_VENDOR_PROCESSING`, `CONCURRENT_MODIFICATION` |
| `OperatorValueResult` | `backend/src/main/java/com/velan/production/execution/internal/domain/OperatorValueResult.java` | `PASS`, `FAIL`, `NA` |
| `OperatorValueStatus` | `backend/src/main/java/com/velan/production/execution/internal/domain/OperatorValueStatus.java` | `DRAFT`, `SUBMITTED` |
| `PieceOperationStatus` | `backend/src/main/java/com/velan/production/execution/internal/domain/PieceOperationStatus.java` | `PENDING`, `WAITING`, `READY`, `OPENED`, `QC_PENDING`, `QC_IN_PROGRESS`, `PASSED`, `FAILED`, `CONCESSION_ACCEPTED`, `BYPASSED`, `CANCELLED`, `SUPERSEDED`, `RESOLVED_BY_EXTRA` |
| `PieceStatus` | `backend/src/main/java/com/velan/production/execution/internal/domain/PieceStatus.java` | `CREATED`, `AWAITING_MATERIAL`, `IN_PRODUCTION`, `ON_HOLD_QC_FAILED`, `IN_PRODUCTION_EXTRA_PROCESS`, `IN_PRODUCTION_REWORK`, `AWAITING_REPLACEMENT_RELEASE`, `COMPLETED`, `SCRAPPED`, `REJECTED`, `CANCELLED` |
| `ToleranceFlag` | `backend/src/main/java/com/velan/production/execution/internal/domain/ToleranceFlag.java` | `STATIC_MISMATCH`, `OUT_OF_TOLERANCE` |
| `OperationControlType` | `backend/src/main/java/com/velan/production/execution/internal/domain/operationcontrol/OperationControlType.java` | `ADD`, `BYPASS`, `RESEQUENCE`, `REOPEN` |
| `ModuleAccessState` | `backend/src/main/java/com/velan/production/iam/api/domain/ModuleAccessState.java` | `ROLE_DEFAULT`, `ALLOW`, `DENY`, `MIXED` |
| `ModuleTargetState` | `backend/src/main/java/com/velan/production/iam/api/domain/ModuleTargetState.java` | `ROLE_DEFAULT`, `ALLOW`, `DENY` |
| `PermissionSource` | `backend/src/main/java/com/velan/production/iam/api/domain/PermissionSource.java` | `ROLE`, `OVERRIDE_ALLOW`, `OVERRIDE_DENY`, `NONE` |
| `PermissionEffect` | `backend/src/main/java/com/velan/production/iam/internal/domain/PermissionEffect.java` | `ALLOW`, `DENY` |
| `AttentionReason` | `backend/src/main/java/com/velan/production/integration/api/domain/AttentionReason.java` | `MISSING_PO`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT` |
| `EcrConnectorMode` | `backend/src/main/java/com/velan/production/integration/api/domain/EcrConnectorMode.java` | `DISABLED`, `FAKE`, `LIVE` |
| `EcrReplacementIssueStatus` | `backend/src/main/java/com/velan/production/integration/api/domain/EcrReplacementIssueStatus.java` | `PENDING`, `ISSUED` |
| `EcrSendOutcome` | `backend/src/main/java/com/velan/production/integration/api/domain/EcrSendOutcome.java` | `SENT`, `RETRYABLE_FAILURE`, `AMBIGUOUS_TIMEOUT`, `FATAL`, `DISABLED` |
| `IntegrationResultState` | `backend/src/main/java/com/velan/production/integration/api/domain/IntegrationResultState.java` | `AVAILABLE`, `DISABLED`, `FAILED` |
| `RequeueOutcome` | `backend/src/main/java/com/velan/production/integration/api/domain/RequeueOutcome.java` | `REQUEUED`, `NOT_FOUND`, `ALREADY_PENDING`, `PAYLOAD_UNUSABLE` |
| `RmConnectorMode` | `backend/src/main/java/com/velan/production/integration/api/domain/RmConnectorMode.java` | `DISABLED`, `FAKE`, `LIVE` |
| `RmContractVersion` | `backend/src/main/java/com/velan/production/integration/api/domain/RmContractVersion.java` | `LEGACY`, `V1` |
| `RmMappingIssueCode` | `backend/src/main/java/com/velan/production/integration/api/domain/RmMappingIssueCode.java` | `MISSING_RM_SC_ID`, `BLANK_SC_NUMBER`, `BLANK_PO_NUMBER`, `UNKNOWN_STATUS`, `EMPTY_ITEMS`, `MISSING_RM_ITEM_ID`, `BLANK_PART_NAME`, `INVALID_QUANTITY_FORMAT`, `FRACTIONAL_QUANTITY`, `NON_POSITIVE_QUANTITY`, `DUPLICATE_PART_NAME_IN_SC`, `INVALID_CONTRACT_PAYLOAD`, `INVALID_TOMBSTONE` |
| `RmScStatus` | `backend/src/main/java/com/velan/production/integration/api/domain/RmScStatus.java` | `DRAFT`, `SUBMITTED`, `STORES_PENDING`, `PARTIALLY_ISSUED`, `ISSUED`, `IN_PRODUCTION`, `ADDITIONAL_REQUEST`, `COMPLETED`, `CLOSED`, `REJECTED`, `ACTIVE` |
| `RmTombstoneType` | `backend/src/main/java/com/velan/production/integration/api/domain/RmTombstoneType.java` | `SC_DELETED`, `ITEM_DELETED` |
| `BuildStatus` | `backend/src/main/java/com/velan/production/integration/internal/domain/BuildStatus.java` | `BUILT`, `SKIPPED_MISSING_PO`, `SKIPPED_NOT_EXECUTED`, `SKIPPED_SC_CANCELLED`, `SKIPPED_NOT_ECR_TYPE` |
| `OutboxEventStatus` | `backend/src/main/java/com/velan/production/integration/internal/domain/OutboxEventStatus.java` | `PENDING`, `IN_FLIGHT`, `PUBLISHED`, `RETRY_SCHEDULED`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT` |
| `OutboxEventType` | `backend/src/main/java/com/velan/production/integration/internal/domain/OutboxEventType.java` | `ECR_EXCEPTION_RAISED`, `STORAGE_DELETE` |
| `RmEntityType` | `backend/src/main/java/com/velan/production/integration/internal/domain/RmEntityType.java` | `SC`, `MATERIAL_ISSUE`, `VENDOR_DC`, `ECR_ISSUE` |
| `RmInboxEventStatus` | `backend/src/main/java/com/velan/production/integration/internal/domain/RmInboxEventStatus.java` | `PENDING`, `CONSUMED`, `IGNORED`, `FAILED` |
| `RmSyncOutcome` | `backend/src/main/java/com/velan/production/integration/internal/domain/RmSyncOutcome.java` | `COMPLETED`, `ALREADY_RUNNING`, `SKIPPED_NOT_LIVE` |
| `RmSyncStatus` | `backend/src/main/java/com/velan/production/integration/internal/domain/RmSyncStatus.java` | `STARTED`, `SUCCESS`, `FAILED` |
| `RmSyncTriggerType` | `backend/src/main/java/com/velan/production/integration/internal/domain/RmSyncTriggerType.java` | `SCHEDULED`, `MANUAL` |
| `EmailMode` | `backend/src/main/java/com/velan/production/notification/api/domain/EmailMode.java` | `DISABLED`, `FAKE`, `LIVE` |
| `EmailOutboxStatus` | `backend/src/main/java/com/velan/production/notification/api/domain/EmailOutboxStatus.java` | `PENDING`, `IN_FLIGHT`, `SENT`, `RETRYABLE_FAILURE`, `DEAD_LETTER`, `AMBIGUOUS` |
| `MailOutcome` | `backend/src/main/java/com/velan/production/notification/api/domain/MailOutcome.java` | `SENT`, `RETRYABLE_FAILURE`, `PERMANENT_FAILURE`, `AMBIGUOUS` |
| `NotificationEventType` | `backend/src/main/java/com/velan/production/notification/api/domain/NotificationEventType.java` | `QC_PENDING_DISPOSITION`, `MATERIAL_READY`, `MATERIAL_REDUCED`, `VENDOR_DC_ATTENTION`, `ECR_DELIVERY_FAILED`, `REPLACEMENT_AWAITING_RELEASE`, `SC_DELIVERED`, `DAILY_PRIORITY_ASSIGNED`, `DAILY_REPORT_READY` |
| `NotificationPriority` | `backend/src/main/java/com/velan/production/notification/api/domain/NotificationPriority.java` | `CRITICAL`, `HIGH`, `NORMAL`, `LOW` |
| `DynamicValuesScopeType` | `backend/src/main/java/com/velan/production/order/api/domain/DynamicValuesScopeType.java` | `SC`, `PO` |
| `ImportBatchStatus` | `backend/src/main/java/com/velan/production/order/api/domain/ImportBatchStatus.java` | `PREVIEWED`, `COMMITTED` |
| `CycleMode` | `backend/src/main/java/com/velan/production/order/internal/domain/CycleMode.java` | `BASELINE`, `AWAIT_FULL_POLL`, `POST_BASELINE` |
| `DynamicValuesExcelColumn` | `backend/src/main/java/com/velan/production/order/internal/domain/DynamicValuesExcelColumn.java` | `PRODUCT_CODE`, `OPERATION_CODE`, `PARAMETERS_NAME`, `MIN`, `MAX`, `TARGET` |
| `ImportSource` | `backend/src/main/java/com/velan/production/order/internal/domain/ImportSource.java` | `RM`, `EXCEL` |
| `IntakeSource` | `backend/src/main/java/com/velan/production/order/internal/domain/IntakeSource.java` | `RM`, `MANUAL`, `EXCEL` |
| `MaterialSource` | `backend/src/main/java/com/velan/production/order/internal/domain/MaterialSource.java` | `RM`, `MANUAL` |
| `MaterialStatus` | `backend/src/main/java/com/velan/production/order/internal/domain/MaterialStatus.java` | `NOT_ISSUED`, `PARTIALLY_ISSUED`, `ISSUED` |
| `PostBaselineAction` | `backend/src/main/java/com/velan/production/order/internal/domain/PostBaselineAction.java` | `ALREADY_IMPORTED_REGISTRY_ONLY`, `BASELINE_REGISTRY_ONLY`, `AUTO_CREATE`, `REGISTER_AVAILABLE_FOR_IMPORT`, `REGISTER_IGNORED_STATUS` |
| `PurchaseOrderStatus` | `backend/src/main/java/com/velan/production/order/internal/domain/PurchaseOrderStatus.java` | `ACTIVE`, `CANCELLED` |
| `RevisionOutcome` | `backend/src/main/java/com/velan/production/order/internal/domain/RevisionOutcome.java` | `APPLIED`, `PARTIAL_APPLIED`, `PROPOSED`, `HEADER_ONLY`, `NO_OP` |
| `RmAttentionPolicy$ReasonGroup` | `backend/src/main/java/com/velan/production/order/internal/domain/RmAttentionPolicy.java` | `RM_ONLY`, `PRODUCTION_FIXABLE`, `REVISION_18_5`, `VENDOR_DC` |
| `RmAttentionReasonCode` | `backend/src/main/java/com/velan/production/order/internal/domain/RmAttentionReasonCode.java` | `MISSING_RM_SC_ID`, `BLANK_SC_NUMBER`, `BLANK_PO_NUMBER`, `MISSING_RM_ITEM_ID`, `BLANK_PART_NAME`, `FRACTIONAL_QUANTITY`, `NON_POSITIVE_QUANTITY`, `INVALID_QUANTITY_FORMAT`, `QUANTITY_EXCEEDS_MAX`, `SET_QUANTITY_INVALID`, `SET_NAME_ALREADY_SUFFIXED`, `PRODUCT_NAME_TOO_LONG`, `DUPLICATE_PRODUCT_IN_SC`, `PRODUCT_CAP_EXCEEDED`, `SC_NUMBER_CLASH`, `PO_NUMBER_TOO_LONG`, `SC_NUMBER_TOO_LONG`, `EMPTY_ITEMS`, `UNKNOWN_RM_STATUS`, `EXTENSION_MISMATCH`, `EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES`, `INACTIVE_PRODUCT_MATCH`, `TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED`, `PRODUCT_SWAP_REQUIRES_CONFIRMATION`, `POST_START_REVISION_PROPOSAL`, `RM_SC_REJECTED`, `RM_SC_DELETED`, `RM_ITEM_DELETED`, `PO_CANCELLED`, `PO_SC_CAP_EXCEEDED`, `PO_RM_REF_MISMATCH`, `INTAKE_FAILED`, `INVALID_CONTRACT_PAYLOAD`, `RM_SC_IDENTITY_CHANGED`, `QC_FAILED_PENDING_DISPOSITION`, `MATERIAL_REDUCED`, `MATERIAL_READY`, `RM_DC_SC_UNKNOWN`, `RM_DC_SC_MATCH_NON_RM`, `RM_DC_SC_CANCELLED`, `RM_DC_PRODUCT_UNMATCHED`, `RM_DC_SET_SPLIT_REQUIRED`, `RM_DC_STEP_AMBIGUOUS`, `RM_DC_DUPLICATES_MANUAL`, `RM_DC_QTY_BELOW_TAGGED`, `RM_DC_RECEIVED_EXCEEDS_SENT`, `RM_DC_STATUS_REGRESSED`, `RM_DC_PRE_CUTOVER`, `RM_DC_DELETED` |
| `RmAttentionSeverity` | `backend/src/main/java/com/velan/production/order/internal/domain/RmAttentionSeverity.java` | `ERROR`, `WARN` |
| `RmAttentionStatus` | `backend/src/main/java/com/velan/production/order/internal/domain/RmAttentionStatus.java` | `OPEN`, `RESOLVED`, `DISMISSED` |
| `RmDiffChangeType` | `backend/src/main/java/com/velan/production/order/internal/domain/RmDiffChangeType.java` | `HEADER_REJECTED_IN_RM`, `ITEM_ADDED`, `ITEM_REMOVED`, `ITEM_QUANTITY_CHANGED`, `ITEM_RELINKED`, `ITEM_PRODUCT_SWAPPED`, `ITEM_SET_FLAG_CHANGED`, `ITEM_EXTENSION_CHANGED` |
| `RmDiffClassification` | `backend/src/main/java/com/velan/production/order/internal/domain/RmDiffClassification.java` | `SAFE`, `NEEDS_PM`, `POST_START_PROPOSAL` |
| `RmRevisionSource` | `backend/src/main/java/com/velan/production/order/internal/domain/RmRevisionSource.java` | `RM`, `MANUAL` |
| `RmRevisionStatus` | `backend/src/main/java/com/velan/production/order/internal/domain/RmRevisionStatus.java` | `PROPOSED`, `APPLIED`, `DISMISSED` |
| `ScArchiveStatus` | `backend/src/main/java/com/velan/production/order/internal/domain/ScArchiveStatus.java` | `EXPORTED`, `PURGE_APPROVED`, `PURGED` |
| `ScStatus` | `backend/src/main/java/com/velan/production/order/internal/domain/ScStatus.java` | `DRAFT_INTAKE`, `ACTIVE`, `CANCELLED`, `ARCHIVED` |
| `SetHalf` | `backend/src/main/java/com/velan/production/order/internal/domain/SetHalf.java` | `HM`, `LM` |
| `SetProductOrigin` | `backend/src/main/java/com/velan/production/order/internal/domain/SetProductOrigin.java` | `PLAIN`, `SET_HM`, `SET_LM` |
| `SingleScOutcome` | `backend/src/main/java/com/velan/production/order/internal/domain/SingleScOutcome.java` | `CREATED`, `ALREADY_IMPORTED`, `FLAGGED`, `RETRY_SCHEDULED`, `FAILED_TERMINAL` |
| `WorkerRunOutcome` | `backend/src/main/java/com/velan/production/order/internal/domain/WorkerRunOutcome.java` | `COMPLETED`, `SKIPPED_DISABLED`, `SKIPPED_ALREADY_RUNNING` |
| `EcrSyncStatus` | `backend/src/main/java/com/velan/production/qcexception/internal/domain/EcrSyncStatus.java` | `PENDING`, `SENT`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT`, `RESOLVED_MANUALLY` |
| `PmDispositionType` | `backend/src/main/java/com/velan/production/qcexception/internal/domain/PmDispositionType.java` | `CONTINUE`, `EXTRA_PROCESS`, `RETURN_TO_EARLIER_OPERATION`, `REJECT_AND_RESTART` |
| `QcExceptionStatus` | `backend/src/main/java/com/velan/production/qcexception/internal/domain/QcExceptionStatus.java` | `PENDING_PM_DISPOSITION`, `RESOLVED_CONCESSION`, `RESOLVED_EXTRA_PROCESS`, `RESOLVED_REWORK`, `RESOLVED_SCRAP`, `CLOSED` |
| `QcExceptionType` | `backend/src/main/java/com/velan/production/qcexception/internal/domain/QcExceptionType.java` | `DIMENSION_OUT`, `VISUAL_DEFECT`, `QC_FAIL`, `OTHER` |
| `AwaitingAssignmentReasonCode` | `backend/src/main/java/com/velan/production/quality/api/domain/AwaitingAssignmentReasonCode.java` | `EXTRA_PROCESS_AWAITING_ASSIGNMENT`, `RETURN_AWAITING_ASSIGNMENT` |
| `EcrDeliveryStatus` | `backend/src/main/java/com/velan/production/quality/api/domain/EcrDeliveryStatus.java` | `PENDING`, `SENT`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT`, `RESOLVED_MANUALLY` |
| `ExecutionType` | `backend/src/main/java/com/velan/production/quality/api/domain/ExecutionType.java` | `EXTRA_PROCESS`, `RETURN`, `REJECT_AND_RESTART`, `CONTINUE` |
| `PmDispositionType` | `backend/src/main/java/com/velan/production/quality/api/domain/PmDispositionType.java` | `CONTINUE`, `EXTRA_PROCESS`, `RETURN`, `REJECT_AND_RESTART` |
| `QcExceptionStatus` | `backend/src/main/java/com/velan/production/quality/api/domain/QcExceptionStatus.java` | `OPEN`, `DECIDED`, `EXECUTED`, `RESOLVED`, `CANCELLED` |
| `MeasurementResult` | `backend/src/main/java/com/velan/production/quality/internal/domain/MeasurementResult.java` | `PASS`, `FAIL`, `NA` |
| `QcInspectionDecision` | `backend/src/main/java/com/velan/production/quality/internal/domain/QcInspectionDecision.java` | `SCHEDULED`, `CLAIMED_IN_PROGRESS`, `PASSED`, `FAILED`, `CANCELLED` |
| `QcSubmissionOutcome` | `backend/src/main/java/com/velan/production/quality/internal/domain/QcSubmissionOutcome.java` | `PASSED`, `FAILED`, `INCOMPLETE` |
| `QcValueStatus` | `backend/src/main/java/com/velan/production/quality/internal/domain/QcValueStatus.java` | `DRAFT`, `SUBMITTED` |
| `ReconciliationAcknowledgementStatus` | `backend/src/main/java/com/velan/production/reconciliation/internal/domain/ReconciliationAcknowledgementStatus.java` | `ACKNOWLEDGED`, `REOPENED` |
| `ReconciliationMismatchType` | `backend/src/main/java/com/velan/production/reconciliation/internal/domain/ReconciliationMismatchType.java` | `ECR_DEAD_LETTER`, `ECR_AMBIGUOUS_TIMEOUT`, `SC_MISSING_IN_PRODUCTION`, `SC_MISSING_IN_RM`, `SC_QUANTITY_MISMATCH`, `VENDOR_DC_QTY_MISMATCH`, `MATERIAL_ISSUE_MISMATCH`, `ECR_PENDING_STALE`, `ECR_SENT_NO_REPORT`, `VENDOR_DC_UNLINKED`, `VENDOR_DC_STATUS_MISMATCH`, `SC_PENDING_REVISION` |
| `ReconciliationRunStatus` | `backend/src/main/java/com/velan/production/reconciliation/internal/domain/ReconciliationRunStatus.java` | `RUNNING`, `COMPLETED`, `FAILED` |
| `ReconciliationSeverity` | `backend/src/main/java/com/velan/production/reconciliation/internal/domain/ReconciliationSeverity.java` | `HIGH`, `MEDIUM`, `LOW` |
| `ReconciliationTriggerType` | `backend/src/main/java/com/velan/production/reconciliation/internal/domain/ReconciliationTriggerType.java` | `SCHEDULED`, `MANUAL` |
| `DailyReportRunStatus` | `backend/src/main/java/com/velan/production/report/domain/DailyReportRunStatus.java` | `PENDING`, `GENERATED`, `FAILED` |
| `AuditAction` | `backend/src/main/java/com/velan/production/shared/audit/AuditAction.java` | `CREATE`, `UPDATE`, `DELETE`, `STATUS_CHANGE`, `APPROVAL`, `PERMISSION_OVERRIDE`, `CANCELLATION`, `BYPASS`, `REOPEN`, `ADD_OPERATION`, `RESEQUENCE`, `REASSIGNMENT`, `LOGIN_SUCCESS`, `LOGIN_FAILURE`, `LOCKOUT`, `PASSWORD_CHANGE`, `TOKEN_REFRESH`, `LOGOUT`, `TOKEN_REUSE_DETECTED`, `ACCESS_DENIED` |
| `ErrorCode` | `backend/src/main/java/com/velan/production/shared/error/ErrorCode.java` | `ERR_VALIDATION`, `ERR_UNAUTHORIZED`, `ERR_FORBIDDEN`, `ERR_NOT_FOUND`, `ERR_CONFLICT`, `ERR_BUSINESS_RULE`, `ERR_IDEMPOTENCY`, `ERR_UNSUPPORTED`, `ERR_UNAVAILABLE`, `ERR_INTERNAL`, `ERR_RATE_LIMITED`, `ERR_PASSWORD_CHANGE_REQUIRED` |
| `AppModule` | `backend/src/main/java/com/velan/production/shared/security/domain/AppModule.java` | `APP_CORE`, `SIZE_CARDS`, `ENGINEERING_MASTER`, `DRAWINGS_TOLERANCE`, `PLANNING`, `EXECUTION`, `QUALITY`, `VENDOR`, `MATERIAL`, `INTEGRATION`, `REPORTS_DASHBOARD`, `AUDIT`, `NOTIFICATIONS`, `ADMIN_GOVERNANCE` |
| `FileCategory` | `backend/src/main/java/com/velan/production/shared/storage/FileCategory.java` | `DRAWING_DOCUMENT`, `SIGNATURE_IMAGE`, `ARCHIVE_PACK` |
| `ToleranceFlag` | `backend/src/main/java/com/velan/production/shared/tolerance/domain/ToleranceFlag.java` | `STATIC_MISMATCH`, `OUT_OF_TOLERANCE` |
| `AttentionType` | `backend/src/main/java/com/velan/production/vendor/api/domain/AttentionType.java` | `CAPACITY_CONFLICT`, `RETURNED_AWAITING_QC`, `OPEN_DC_ON_CANCELLED_SC` |
| `RmDcAttentionCode` | `backend/src/main/java/com/velan/production/vendor/api/domain/RmDcAttentionCode.java` | `RM_DC_SC_UNKNOWN`, `RM_DC_SC_MATCH_NON_RM`, `RM_DC_SC_CANCELLED`, `RM_DC_PRODUCT_UNMATCHED`, `RM_DC_SET_SPLIT_REQUIRED`, `RM_DC_STEP_AMBIGUOUS`, `RM_DC_DUPLICATES_MANUAL`, `RM_DC_QTY_BELOW_TAGGED`, `RM_DC_RECEIVED_EXCEEDS_SENT`, `RM_DC_STATUS_REGRESSED`, `RM_DC_PRE_CUTOVER`, `RM_DC_DELETED` |
| `VendorDcSource` | `backend/src/main/java/com/velan/production/vendor/api/domain/VendorDcSource.java` | `MANUAL`, `RM` |
| `VendorDcStatus` | `backend/src/main/java/com/velan/production/vendor/api/domain/VendorDcStatus.java` | `NOT_RECEIVED`, `OPEN`, `PARTIAL`, `RECEIVED`, `SHORT_CLOSED`, `CANCELLED` |
| `WorkerOutcome` | `backend/src/main/java/com/velan/production/vendor/internal/domain/WorkerOutcome.java` | `COMPLETED`, `SKIPPED_DISABLED`, `SKIPPED_ALREADY_RUNNING` |
