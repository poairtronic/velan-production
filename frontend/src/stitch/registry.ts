import type { StitchScreenDef } from './types';
import { screen as dashboard } from './screens/dashboard';
import { screen as reports } from './screens/reports';
import { screen as management_analytics } from './screens/management_analytics';
import { screen as purchase_orders } from './screens/purchase_orders';
import { screen as purchase_orders_edit } from './screens/purchase_orders_edit';
import { screen as size_cards } from './screens/size_cards';
import { screen as size_cards_details } from './screens/size_cards_details';
import { screen as size_cards_timeline } from './screens/size_cards_timeline';
import { screen as rm_intake } from './screens/rm_intake';
import { screen as design_inputs } from './screens/design_inputs';
import { screen as process_templates } from './screens/process_templates';
import { screen as process_templates_builder } from './screens/process_templates_builder';
import { screen as operations } from './screens/operations';
import { screen as operations_edit } from './screens/operations_edit';
import { screen as checklists } from './screens/checklists';
import { screen as checklists_edit } from './screens/checklists_edit';
import { screen as parameters } from './screens/parameters';
import { screen as parameters_edit } from './screens/parameters_edit';
import { screen as units } from './screens/units';
import { screen as machines } from './screens/machines';
import { screen as vendors } from './screens/vendors';
import { screen as sections } from './screens/sections';
import { screen as waiting_queue } from './screens/waiting_queue';
import { screen as route_decision } from './screens/route_decision';
import { screen as operator_checksheet } from './screens/operator_checksheet';
import { screen as vendor_dc_tracking } from './screens/vendor_dc_tracking';
import { screen as daily_priorities } from './screens/daily_priorities';
import { screen as pm_board } from './screens/pm_board';
import { screen as pm_op_controls } from './screens/pm_op_controls';
import { screen as schedule_forecast } from './screens/schedule_forecast';
import { screen as my_work } from './screens/my_work';
import { screen as my_work_operation } from './screens/my_work_operation';
import { screen as qc_queue } from './screens/qc_queue';
import { screen as qc_operation } from './screens/qc_operation';
import { screen as vendor_returns } from './screens/vendor_returns';
import { screen as exceptions_ncr } from './screens/exceptions_ncr';
import { screen as reconciliation } from './screens/reconciliation';
import { screen as archive_purge } from './screens/archive_purge';
import { screen as integrations_cleanup } from './screens/integrations_cleanup';
import { screen as users_admin } from './screens/users_admin';
import { screen as departments } from './screens/departments';
import { screen as roles_matrix } from './screens/roles_matrix';
import { screen as audit_logs } from './screens/audit_logs';
import { screen as notification_policy } from './screens/notification_policy';
import { screen as profile } from './screens/profile';
import { screen as design_system } from './screens/design_system';

export const STITCH_SCREENS: readonly StitchScreenDef[] = [
  dashboard,
  reports,
  management_analytics,
  purchase_orders,
  purchase_orders_edit,
  size_cards,
  size_cards_details,
  size_cards_timeline,
  rm_intake,
  design_inputs,
  process_templates,
  process_templates_builder,
  operations,
  operations_edit,
  checklists,
  checklists_edit,
  parameters,
  parameters_edit,
  units,
  machines,
  vendors,
  sections,
  waiting_queue,
  route_decision,
  operator_checksheet,
  vendor_dc_tracking,
  daily_priorities,
  pm_board,
  pm_op_controls,
  schedule_forecast,
  my_work,
  my_work_operation,
  qc_queue,
  qc_operation,
  vendor_returns,
  exceptions_ncr,
  reconciliation,
  archive_purge,
  integrations_cleanup,
  users_admin,
  departments,
  roles_matrix,
  audit_logs,
  notification_policy,
  profile,
  design_system,
];

export const STITCH_SCREEN_BY_ID: Record<string, StitchScreenDef> = Object.fromEntries(
  STITCH_SCREENS.map((s) => [s.id, s])
);