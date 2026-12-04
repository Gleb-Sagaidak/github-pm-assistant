import type { LabelRole, LabelView, RoleAssignment } from '../api/types'

/** What the team lead changed in one row; a field that is absent is as the server has it. */
export interface RoleEdit {
  role?: LabelRole | ''
  definition?: string
  priorityRank?: string
}

export type Edits = Record<string, RoleEdit>

export interface EffectiveRole {
  role: LabelRole | ''
  definition: string
  priorityRank: string
}

/** The role of a label as the screen shows it: the server's value with the team lead's edit on top. */
export function effectiveRole(label: LabelView, edit: RoleEdit | undefined): EffectiveRole {
  return {
    role: edit?.role ?? label.role ?? '',
    definition: edit?.definition ?? label.definition ?? '',
    priorityRank: edit?.priorityRank ?? (label.priorityRank === null ? '' : String(label.priorityRank)),
  }
}

/** Problems that would make the server refuse the roles, found before sending. Keys are label ids. */
export function validateRoles(labels: LabelView[], edits: Edits): Record<string, string> {
  const problems: Record<string, string> = {}
  const ranks = new Map<number, string[]>()
  for (const label of labels) {
    if (label.removed) continue
    const effective = effectiveRole(label, edits[label.id])
    if (effective.role !== 'PRIORITY') continue
    const rank = Number(effective.priorityRank)
    if (!effective.priorityRank.trim() || !Number.isInteger(rank) || rank < 1) {
      problems[label.id] = 'A priority needs a rank of 1 or more (1 is the most urgent)'
      continue
    }
    ranks.set(rank, [...(ranks.get(rank) ?? []), label.id])
  }
  for (const [rank, ids] of ranks) {
    if (ids.length > 1) ids.forEach((id) => (problems[id] = `Rank ${rank} is used by more than one label`))
  }
  return problems
}

/** The body of `PUT .../labels`: the rows that were edited and have a role. */
export function toAssignments(labels: LabelView[], edits: Edits): RoleAssignment[] {
  const assignments: RoleAssignment[] = []
  for (const label of labels) {
    const edit = edits[label.id]
    if (!edit || label.removed) continue
    const effective = effectiveRole(label, edit)
    if (effective.role === '') continue
    assignments.push({
      labelId: label.id,
      role: effective.role,
      definition: effective.definition.trim() || null,
      priorityRank: effective.role === 'PRIORITY' ? Number(effective.priorityRank) : null,
    })
  }
  return assignments
}
