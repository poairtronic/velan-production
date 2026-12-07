# Actual API Implementation Inventory

**Audit Date:** 2026-12-07  
**Implemented Controllers:** **33** controllers under `com.velan.production.*.api`  
**Total Implemented Endpoints:** **145** REST endpoints (plus Spring Boot Actuator `/actuator/health/**`)

---

## 1. Implemented Endpoints by Module

### 1.1 `iam` — Authentication, Users, Roles & Organization (6 Controllers)

| Module | HTTP Method | Endpoint | Controller | Service | Repository | Status | Test Evidence |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `iam` | `POST` | `/api/v1/auth/login` | `AuthController` | `AuthService` | `JdbcAuthRepository` | COMPLETED | `AuthLoginIntegrationTests`, `AuthEndToEndIntegrationTests` |
| `iam` | `POST` | `/api/v1/auth/refresh` | `AuthController` | `AuthService` | `JdbcAuthRepository` | COMPLETED | `AuthSessionIntegrationTests` |
| `iam` | `POST` | `/api/v1/auth/logout` | `AuthController` | `AuthService` | `JdbcAuthRepository` | COMPLETED | `AuthSessionIntegrationTests` |
| `iam` | `POST` | `/api/v1/auth/change-password` | `AuthController` | `AuthService` | `JdbcAuthRepository` | COMPLETED | `AuthSessionIntegrationTests`, `LoginRateLimitAndPasswordChangeGateTests` |
| `iam` | `GET` | `/api/v1/auth/me` | `AuthController` | `AuthService` | `JdbcAuthRepository` | COMPLETED | `AuthEndToEndIntegrationTests` |
| `iam` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status` | `/api/v1/departments` | `DepartmentController` | `DepartmentService` | `JdbcDepartmentRepository` | COMPLETED | `DepartmentAndSectionIntegrationTests`, `DepartmentAndSectionSecurityTests` |
| `iam` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status` | `/api/v1/sections` | `SectionController` | `SectionService` | `JdbcSectionRepository` | COMPLETED | `DepartmentAndSectionIntegrationTests`, `DepartmentAndSectionSecurityTests` |
| `iam` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status`, `POST /{id}/reset-password`, `POST /{id}/unlock`, `PUT /{id}/role`, `PUT /{id}/sections` | `/api/v1/users` | `UserController` | `UserManagementService` | `JdbcUserRepository` | COMPLETED | `UserEndToEndIntegrationTests`, `UserControllerSecurityTests` |
| `iam` | `GET /roles`, `GET /roles/{roleName}`, `GET /permissions/catalog` | `/api/v1` | `RoleController` | `RoleCatalogService` | `JdbcRoleRepository` | COMPLETED | `Phase10HardeningTests` |
| `iam` | `GET /access`, `GET /permissions`, `PUT /access/modules/{module}`, `PUT /access/permissions/{permission}`, `DELETE /access/permissions/{permission}` | `/api/v1/users/{id}` | `UserAccessController` | `UserAccessService` | `JdbcUserAccessRepository` | COMPLETED | `UserAccessControllerSecurityTests`, `ThreeOperatorsAccessIntegrationTests` |

### 1.2 `engineering`, `execution` (Master), `vendor` (Master) — Master Data, Templates & Drawings (13 Controllers)

| Module | HTTP Method | Endpoint | Controller | Service | Repository | Status | Test Evidence |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `engineering` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status` | `/api/v1/units` | `UnitController` | `UnitService` | `JdbcUnitRepository` | COMPLETED | `UnitsIntegrationTests`, `UnitsSecurityTests` |
| `engineering` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status` | `/api/v1/parameters` | `ParameterController` | `ParameterService` | `JdbcParameterRepository` | COMPLETED | `ParametersIntegrationTests`, `ParametersSecurityTests` |
| `engineering` | `GET`, `POST`, `PUT /{optionId}`, `PATCH /{optionId}/status`, `PUT /reorder` | `/api/v1/parameters/{parameterId}/options` | `ParameterOptionController` | `ParameterOptionService` | `JdbcParameterOptionRepository` | COMPLETED | `ParametersIntegrationTests` |
| `engineering` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status` | `/api/v1/checklists` | `ChecklistController` | `ChecklistService` | `JdbcChecklistRepository` | COMPLETED | `ChecklistsIntegrationTests`, `ChecklistsSecurityTests` |
| `engineering` | `GET`, `POST`, `DELETE /{parameterId}`, `PUT /reorder` | `/api/v1/checklists/{checklistId}/parameters` | `ChecklistParameterController` | `ChecklistParameterService` | `JdbcChecklistParameterRepository` | COMPLETED | `ChecklistsIntegrationTests` |
| `engineering` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status` | `/api/v1/operations` | `OperationController` | `OperationService` | `JdbcOperationRepository` | COMPLETED | `OperationsIntegrationTests`, `OperationsSecurityTests` |
| `engineering` | `GET/POST/DELETE/PUT /checklists*`, `/parameters*`, `/machines*` | `/api/v1/operations/{operationId}` | `OperationLinkController` | `OperationLinkService` | `JdbcOperationLinkRepository` | COMPLETED | `OperationsIntegrationTests` |
| `execution` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status` | `/api/v1/machines` | `MachineController` | `MachineService` | `JdbcMachineRepository` | COMPLETED | `MachinesIntegrationTests`, `MachinesAndVendorsSecurityTests` |
| `vendor` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `PATCH /{id}/status` | `/api/v1/vendors` | `VendorController` | `VendorService` | `JdbcVendorRepository` | COMPLETED | `VendorsIntegrationTests`, `MachinesAndVendorsSecurityTests` |
| `engineering` | `GET`, `GET /{id}`, `POST`, `PUT /{id}`, `POST /{id}/activate`, `POST /{id}/deactivate`, `POST /{id}/reactivate`, `POST /{id}/clone`, `GET /{id}/startability`, `GET /{id}/usage`, `POST/PUT/DELETE /{id}/steps*` | `/api/v1/process-templates` | `ProcessTemplateController` | `ProcessTemplateService` | `JdbcProcessTemplateRepository` | COMPLETED | `ProcessTemplatesIntegrationTests`, `ProcessTemplatesSecurityTests` |
| `engineering` | `POST /apply-preview`, `POST /apply`, `GET /apply-reports`, `GET /apply-reports/{reportId}` | `/api/v1/process-templates/{id}` | `ProcessTemplateApplyController` | `TemplateApplyService` | `JdbcTemplateApplyRepository` | COMPLETED | `TemplateApplyIntegrationTests`, `ProcessTemplateApplySecurityTests` |
| `engineering` | `POST /size-cards/{scId}/drawings`, `GET /size-cards/{scId}/drawings`, `POST /drawings/{drawingId}/replace`, `DELETE /drawings/{drawingId}`, `GET /drawings/{drawingId}/download-link`, `GET /drawings/{drawingId}/content` | `/api/v1` | `DrawingController` | `DrawingService` | `JdbcDrawingRepository` | PARTIALLY COMPLETED (`20.7` live R2 pending) | `DrawingApiIntegrationTests`, `DrawingRbacIntegrationTests`, `DrawingServiceTests` |
| `engineering` | `GET /status`, `GET /dead-letters`, `POST /dead-letters/{id}/retry` | `/api/v1/admin/storage/cleanup` | `StorageCleanupAdminController` | `StorageCleanupAdminService` | `JdbcStorageDeleteOutboxStore` (`integration`) | COMPLETED | `StorageCleanupIntegrationTests`, `StorageCleanupAdminControllerSecurityTests` |

### 1.3 `order` — PO/SC Intake, Dynamic Excel, RM Intake, Pieces & Tolerances (12 Controllers)

| Module | HTTP Method | Endpoint | Controller | Service | Repository | Status | Test Evidence |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `order` | `POST`, `GET`, `GET /{id}`, `POST /{id}/cancel` | `/api/v1/purchase-orders` | `PurchaseOrderController` | `PurchaseOrderService` | `JdbcOrderRepository` | COMPLETED | `OrderIntakeIntegrationTests`, `OrderSecurityTests` |
| `order` | `POST`, `GET`, `GET /{id}`, `GET /{scId}/start-readiness`, `POST /{scId}/start`, `POST /{scId}/cancel` | `/api/v1/size-cards` | `SizeCardController` | `SizeCardService` | `JdbcOrderRepository` | COMPLETED | `OrderIntakeIntegrationTests`, `PieceGenerationLifecycleIntegrationTests` |
| `order` | `POST`, `PUT /{scProductId}`, `DELETE /{scProductId}`, `POST /{scProductId}/convert-to-set` | `/api/v1/size-cards/{scId}/products` | `SizeCardProductController` | `SizeCardProductService` | `JdbcOrderRepository` | COMPLETED | `OrderIntakeIntegrationTests`, `RmAttentionAndConvertToSetIntegrationTests` |
| `order` | `GET /resolve`, `PATCH /{productId}/extension` | `/api/v1/products` | `ProductResolveController` | `OrderProductResolver`, `SizeCardProductService` | `JdbcOrderRepository` | COMPLETED | `OrderIntakeIntegrationTests`, `PieceGenerationHardeningAndDrillTests` |
| `order` | `GET /selectable-templates`, `PUT /template` | `/api/v1/size-cards/{scId}/products/{scProductId}` | `ProductTemplateSelectionController` | `ProductTemplateSelectionService` | `JdbcOrderRepository` | COMPLETED | `ProductTemplateSelectionIntegrationTests` |
| `order` | `GET /template`, `POST /preview`, `POST /commit` | `/api/v1/dynamic-values/import` | `DynamicValuesImportController` | `DynamicValuesTemplateGenerator`, `DynamicValuesImportPreviewService`, `DynamicValuesImportCommitService` | `JdbcImportBatchRepository` | COMPLETED | `DynamicValuesImportPreviewIntegrationTests`, `DynamicValuesImportCommitIntegrationTests` |
| `order` | `GET`, `GET /{importBatchId}`, `GET /{importBatchId}/errors.csv` | `/api/v1/dynamic-values/imports` | `DynamicValuesImportHistoryController` | `DynamicValuesImportHistoryService` | `JdbcImportBatchRepository` | COMPLETED | `DynamicValuesImportHistoryIntegrationTests` |
| `order` | `GET /status`, `GET /available`, `POST /available/{rmScId}/import` | `/api/v1/rm-intake` | `RmIntakeController` | `RmOnDemandImportService` | `JdbcRmIntakeRepository` | COMPLETED | `RmOnDemandImportIntegrationTests` |
| `order` | `GET`, `GET /summary`, `GET /{id}`, `POST /{id}/dismiss`, `POST /{id}/resolve`, `POST /{id}/re-evaluate` | `/api/v1/rm-intake/attention` | `RmAttentionController` | `RmAttentionService` | `JdbcRmIntakeRepository` | COMPLETED | `RmAttentionAndConvertToSetIntegrationTests` |
| `order` | `GET`, `GET /{revisionId}`, `POST /{revisionId}/acknowledge`, `POST /{revisionId}/dismiss` | `/api/v1/size-cards/{scId}/rm-revisions` | `RmRevisionController` | `RmRevisionQueryService`, `RmScRevisionService` | `JdbcRmIntakeRepository` | COMPLETED | `RmScRevisionAndAbsenceIntegrationTests` |
| `order` | `GET /size-cards/{scId}/products/{scProductId}/pieces`, `GET /pieces/{pieceId}`, `GET /size-cards/{scId}/pieces/summary` | `/api/v1` | `PieceReadController` | `PieceReadService` | `JdbcOrderRepository` | COMPLETED | `PieceReadIntegrationTests`, `PieceReadServiceTests` |
| `order` | `GET /size-cards/{scId}/products/{scProductId}/tolerances`, `GET /piece-operations/{pieceOperationId}/tolerances` | `/api/v1` | `TolerancesReadController` | `TolerancesReadService` | `JdbcOrderRepository` | IN PROGRESS (21.2) | `TolerancesReadMapperTests`, `TolerancesReadServiceTests`, `TolerancesReadControllerSecurityTests` (Gate pending) |

### 1.4 `integration` — RM & ECR Admin APIs (2 Controllers)

| Module | HTTP Method | Endpoint | Controller | Service | Repository | Status | Test Evidence |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `integration` | `GET /status`, `GET /runs`, `GET /inbox/summary`, `GET /inbox`, `GET /inbox/{id}`, `POST /refresh` | `/api/v1/admin/integrations/rm` | `RmSyncAdminController` | `RmAdminQueryService`, `RmSyncService` | `JdbcRmInboxRepository`, `JdbcRmSyncHistoryRepository` | COMPLETED | `RmSyncAdminIntegrationTests`, `RmSyncAdminSecurityTests` |
| `integration` | `GET /status`, `GET /outbox`, `GET /outbox/{id}`, `POST /outbox/{id}/retry`, `POST /outbox/{id}/resolve` | `/api/v1/admin/integrations/ecr` | `EcrOutboxAdminController` | `EcrOutboxAdminService`, `EcrOutboxQueryService` | `JdbcOutboxEventStore` | COMPLETED | `EcrOutboxAdminIntegrationTests`, `EcrOutboxAdminSecurityTests` |

---

## 2. Planned / NOT IMPLEMENTED APIs (Phases 22–42)

| Planned Capability | Target Module | Planned Phase | Status |
| :--- | :--- | :--- | :--- |
| Material-issued status & PM manual override APIs | `integration` / `execution` | Phase 22 | **NOT IMPLEMENTED** |
| PM daily priority list & work assignment / worklists APIs | `execution` | Phases 23–24 | **NOT IMPLEMENTED** |
| Operator execution (start op, checklist, bulk measurement submit) | `execution` | Phase 25 | **NOT IMPLEMENTED** |
| Tolerance validation engine & post-start tolerance revision APIs | `execution` / `quality` / `order` | Phase 26 (revisions after 27) | **NOT IMPLEMENTED** |
| Blind QC inspection & QC decision / exception APIs | `quality` / `qcexception` | Phases 27–28 | **NOT IMPLEMENTED** |
| Rework, extra process, rewind, scrap & replacement piece APIs | `qcexception` / `execution` / `order` | Phases 29–30 | **NOT IMPLEMENTED** |
| Replacement release gate & PM operation controls (add/skip/resequence/reopen) | `qcexception` / `execution` | Phases 32–33 | **NOT IMPLEMENTED** |
| Vendor DC tracking (manual & RM-synced) & return tagging APIs | `vendor` / `integration` | Phases 34–35 | **NOT IMPLEMENTED** |
| Completion & dispatch confirmation APIs | `order` | Phase 36 | **NOT IMPLEMENTED** |
| In-app notifications & notification policy APIs | `notification` | Phase 37 | **NOT IMPLEMENTED** |
| Dashboard metrics, reports, scheduling/forecast, reconciliation APIs | `order` / `execution` / `integration` | Phases 39–42 | **NOT IMPLEMENTED** |
