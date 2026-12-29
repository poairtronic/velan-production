import React, { useEffect, useState } from 'react';
import { X } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { ALL_ROLES, ROLE_LABELS, type SystemRole } from '@/features/iam/authTypes';
import type {
  CreateUserPayload,
  DepartmentItem,
  SectionItem,
  UpdateUserPayload,
  UserSummaryItem,
} from '@/lib/api/iam';

interface UserFormModalProps {
  mode: 'create' | 'edit';
  embedded?: boolean | undefined;
  initialUser?: UserSummaryItem | null | undefined;
  departments: DepartmentItem[];
  sections: SectionItem[];
  isSubmitting: boolean;
  error: string | null;
  onSubmitCreate: (payload: CreateUserPayload) => void;
  onSubmitEdit: (userId: string, payload: UpdateUserPayload, sectionIds: string[]) => void;
  onCancel: () => void;
}

const SECTION_ROLES = new Set<SystemRole>(['OPERATOR', 'QC']);

export function UserFormModal({
  mode,
  embedded = false,
  initialUser,
  departments,
  sections,
  isSubmitting,
  error,
  onSubmitCreate,
  onSubmitEdit,
  onCancel,
}: UserFormModalProps): React.JSX.Element {
  const [name, setName] = useState(initialUser?.name ?? '');
  const [employeeId, setEmployeeId] = useState(initialUser?.employeeId ?? '');
  const [login, setLogin] = useState(initialUser?.login ?? '');
  const [email, setEmail] = useState(initialUser?.email ?? '');
  const [phone, setPhone] = useState(initialUser?.phone ?? '');
  const [departmentId, setDepartmentId] = useState(
    initialUser?.departmentId ?? departments[0]?.id ?? '',
  );
  const [role, setRole] = useState<SystemRole>(initialUser?.role ?? 'OPERATOR');
  const [selectedSections, setSelectedSections] = useState<string[]>(
    initialUser?.sectionIds ?? [],
  );
  const [validationError, setValidationError] = useState<string | null>(null);

  useEffect(() => {
    setName(initialUser?.name ?? '');
    setEmployeeId(initialUser?.employeeId ?? '');
    setLogin(initialUser?.login ?? '');
    setEmail(initialUser?.email ?? '');
    setPhone(initialUser?.phone ?? '');
    setDepartmentId(initialUser?.departmentId ?? departments[0]?.id ?? '');
    setRole(initialUser?.role ?? 'OPERATOR');
    setSelectedSections(initialUser?.sectionIds ?? []);
    setValidationError(null);
  }, [initialUser, departments]);

  const showSections = SECTION_ROLES.has(role);

  const toggleSection = (sectionId: string): void => {
    setSelectedSections((prev) =>
      prev.includes(sectionId) ? prev.filter((id) => id !== sectionId) : [...prev, sectionId],
    );
  };

  const handleSubmit = (e: React.FormEvent): void => {
    e.preventDefault();
    setValidationError(null);

    if (!name.trim()) {
      setValidationError('Full name is required.');
      return;
    }
    if (!employeeId.trim()) {
      setValidationError('Employee ID is required.');
      return;
    }
    if (!departmentId) {
      setValidationError('Please select a department.');
      return;
    }
    if (mode === 'create') {
      const loginVal = login.trim();
      if (!/^[A-Za-z0-9._-]{3,64}$/.test(loginVal)) {
        setValidationError(
          'Username must be 3–64 characters using letters, digits, dots, underscores, or hyphens.',
        );
        return;
      }
      onSubmitCreate({
        name: name.trim(),
        employeeId: employeeId.trim(),
        login: loginVal,
        departmentId,
        role,
        email: email.trim() || undefined,
        phone: phone.trim() || undefined,
        sectionIds: showSections ? selectedSections : undefined,
      });
    } else if (initialUser) {
      onSubmitEdit(
        initialUser.id,
        {
          name: name.trim(),
          employeeId: employeeId.trim(),
          departmentId,
          email: email.trim() || undefined,
          phone: phone.trim() || undefined,
        },
        showSections ? selectedSections : [],
      );
    }
  };

  const displayError = validationError ?? error;

  const formInner = (
    <form
      onSubmit={handleSubmit}
      className={
        embedded
          ? 'flex h-full flex-col'
          : 'flex max-h-[90vh] w-full max-w-xl flex-col rounded-xl border border-outline-variant/40 bg-surface shadow-xl'
      }
    >
      {!embedded && (
        <div className="flex items-start justify-between border-b border-outline-variant/40 px-5 py-4">
          <div>
            <h2 id="user-form-title" className="text-base font-semibold text-on-surface">
              {mode === 'create' ? 'Add New User' : `Edit User — ${initialUser?.name}`}
            </h2>
            <p className="text-xs text-on-surface-variant">
              {mode === 'create'
                ? 'A compliant temporary password will be generated on creation.'
                : 'Update account profile, department, and assigned shop-floor sections.'}
            </p>
          </div>
          <button
            type="button"
            onClick={onCancel}
            disabled={isSubmitting}
            aria-label="Close"
            className="rounded-lg p-1 text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      )}

      <div className="flex-1 space-y-4 overflow-y-auto px-5 py-4">
        <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
          <div className="space-y-1">
            <label htmlFor={`uf-name-${mode}`} className="text-xs font-medium text-on-surface">
              Full Name <span className="text-error">*</span>
            </label>
            <Input
              id={`uf-name-${mode}`}
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="e.g. Karthik Kumar"
              maxLength={150}
              autoFocus={!embedded}
            />
          </div>

          <div className="space-y-1">
            <label htmlFor={`uf-empid-${mode}`} className="text-xs font-medium text-on-surface">
              Employee ID <span className="text-error">*</span>
            </label>
            <Input
              id={`uf-empid-${mode}`}
              value={employeeId}
              onChange={(e) => setEmployeeId(e.target.value)}
              placeholder="e.g. VP-1042"
              maxLength={64}
            />
          </div>

          <div className="space-y-1">
            <label htmlFor={`uf-login-${mode}`} className="text-xs font-medium text-on-surface">
              Username / Login {mode === 'create' && <span className="text-error">*</span>}
            </label>
            <Input
              id={`uf-login-${mode}`}
              value={login}
              onChange={(e) => setLogin(e.target.value)}
              placeholder="e.g. karthik.k"
              disabled={mode === 'edit'}
              maxLength={64}
            />
            {mode === 'edit' && (
              <p className="text-[11px] text-on-surface-variant">Username cannot be changed.</p>
            )}
          </div>

          <div className="space-y-1">
            <label htmlFor={`uf-dept-${mode}`} className="text-xs font-medium text-on-surface">
              Department <span className="text-error">*</span>
            </label>
            <select
              id={`uf-dept-${mode}`}
              value={departmentId}
              onChange={(e) => setDepartmentId(e.target.value)}
              className="flex h-9 w-full rounded-md border border-outline-variant/60 bg-surface px-3 py-1 text-sm text-on-surface focus:border-primary-container focus:outline-none focus:ring-1 focus:ring-primary-container"
            >
              {departments.length === 0 && <option value="">No active departments</option>}
              {departments.map((d) => (
                <option key={d.id} value={d.id}>
                  {d.name} ({d.code})
                </option>
              ))}
            </select>
          </div>

          <div className="space-y-1">
            <label htmlFor={`uf-email-${mode}`} className="text-xs font-medium text-on-surface">
              Email
            </label>
            <Input
              id={`uf-email-${mode}`}
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="name@company.com"
              maxLength={255}
            />
          </div>

          <div className="space-y-1">
            <label htmlFor={`uf-phone-${mode}`} className="text-xs font-medium text-on-surface">
              Phone
            </label>
            <Input
              id={`uf-phone-${mode}`}
              value={phone}
              onChange={(e) => setPhone(e.target.value)}
              placeholder="+91 98765 43210"
              maxLength={32}
            />
          </div>
        </div>

        {mode === 'create' && (
          <div className="space-y-1">
            <label htmlFor="uf-role" className="text-xs font-medium text-on-surface">
              Assigned Role <span className="text-error">*</span>
            </label>
            <select
              id="uf-role"
              value={role}
              onChange={(e) => setRole(e.target.value as SystemRole)}
              className="flex h-9 w-full rounded-md border border-outline-variant/60 bg-surface px-3 py-1 text-sm text-on-surface focus:border-primary-container focus:outline-none focus:ring-1 focus:ring-primary-container"
            >
              {ALL_ROLES.map((r) => (
                <option key={r} value={r}>
                  {ROLE_LABELS[r]} ({r})
                </option>
              ))}
            </select>
          </div>
        )}

        {showSections && (
          <div className="space-y-2 rounded-lg border border-outline-variant/40 bg-surface-container-low/60 p-3">
            <div>
              <div className="text-xs font-semibold text-on-surface">Assigned Sections</div>
              <p className="text-[11px] text-on-surface-variant">
                Operators and QC users are scoped to their selected shop-floor sections.
              </p>
            </div>
            {sections.length === 0 ? (
              <p className="text-xs text-on-surface-variant">No active sections available.</p>
            ) : (
              <div className="grid grid-cols-2 gap-2">
                {sections.map((sec) => {
                  const checked = selectedSections.includes(sec.id);
                  return (
                    <label
                      key={sec.id}
                      className={`flex cursor-pointer items-center gap-2 rounded-md border px-2.5 py-1.5 text-xs transition-colors ${
                        checked
                          ? 'border-primary-container bg-primary-container/5 font-medium text-on-surface'
                          : 'border-outline-variant/40 bg-surface text-on-surface-variant hover:bg-surface-container-high/50'
                      }`}
                    >
                      <input
                        type="checkbox"
                        checked={checked}
                        onChange={() => toggleSection(sec.id)}
                        className="accent-primary-container"
                      />
                      <span className="truncate">{sec.name}</span>
                    </label>
                  );
                })}
              </div>
            )}
          </div>
        )}

        {displayError && (
          <div className="rounded-lg border border-error/30 bg-error/10 px-3 py-2 text-xs text-error">
            {displayError}
          </div>
        )}
      </div>

      <div className="flex justify-end gap-2 border-t border-outline-variant/40 px-5 py-3">
        {!embedded && (
          <Button type="button" variant="outline" onClick={onCancel} disabled={isSubmitting}>
            Cancel
          </Button>
        )}
        <Button type="submit" disabled={isSubmitting}>
          {isSubmitting
            ? mode === 'create'
              ? 'Creating...'
              : 'Saving...'
            : mode === 'create'
              ? 'Create User'
              : 'Save Profile'}
        </Button>
      </div>
    </form>
  );

  if (embedded) return formInner;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-[1px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="user-form-title"
    >
      {formInner}
    </div>
  );
}
