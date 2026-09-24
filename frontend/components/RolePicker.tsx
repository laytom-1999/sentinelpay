"use client";

import { DEMO_ROLES } from "@/lib/roles";

interface RolePickerProps {
  roleId: string;
  onChange: (roleId: string) => void;
}

export default function RolePicker({ roleId, onChange }: RolePickerProps) {
  return (
    <label className="toolbar">
      Demo identity
      <select value={roleId} onChange={(event) => onChange(event.target.value)}>
        {DEMO_ROLES.map((role) => (
          <option key={role.id} value={role.id}>
            {role.label}
          </option>
        ))}
      </select>
    </label>
  );
}
