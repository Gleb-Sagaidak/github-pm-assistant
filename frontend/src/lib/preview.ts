import type { ActionType, IssueSnapshot } from '../api/types'

/** The part of an action the preview needs. */
export interface PlannedAction {
  type: ActionType
  value: string | null | undefined
}

export interface Preview {
  labelsBefore: string[]
  labelsAfter: string[]
  labelsAdded: string[]
  labelsRemoved: string[]
  assigneesBefore: string[]
  assigneesAfter: string[]
  assigneesAdded: string[]
}

const same = (a: string, b: string) => a.toLowerCase() === b.toLowerCase()
const has = (list: string[], value: string) => list.some((item) => same(item, value))

/**
 * What the issue would look like after the actions, applied in order the way the executor applies them: a label
 * or an assignee that is already there is left alone, and GitHub does not tell names apart by case. Assigning
 * adds a person; it does not remove the others.
 */
export function previewChanges(
  snapshot: Pick<IssueSnapshot, 'labels' | 'assignees'>,
  actions: PlannedAction[],
): Preview {
  let labels = [...snapshot.labels]
  const assignees = [...snapshot.assignees]
  const labelsAdded: string[] = []
  const labelsRemoved: string[] = []
  const assigneesAdded: string[] = []

  for (const { type, value } of actions) {
    if (!value) continue
    if (type === 'ADD_LABEL' && !has(labels, value)) {
      labels.push(value)
      labelsAdded.push(value)
    } else if (type === 'REMOVE_LABEL' && has(labels, value)) {
      labels = labels.filter((label) => !same(label, value))
      labelsRemoved.push(value)
    } else if (type === 'SET_ASSIGNEE' && !has(assignees, value)) {
      assignees.push(value)
      assigneesAdded.push(value)
    }
  }
  return {
    labelsBefore: snapshot.labels,
    labelsAfter: labels,
    labelsAdded,
    labelsRemoved,
    assigneesBefore: snapshot.assignees,
    assigneesAfter: assignees,
    assigneesAdded,
  }
}

/** One line for a list: "+bug, −feature, → alice". */
export function summarizeActions(actions: PlannedAction[]): string {
  return actions
    .filter((action) => action.value)
    .map(({ type, value }) => {
      switch (type) {
        case 'ADD_LABEL':
          return `+${value}`
        case 'REMOVE_LABEL':
          return `−${value}`
        case 'SET_ASSIGNEE':
          return `→ ${value}`
      }
    })
    .join(', ')
}

/** Which parts of the issue differ, named as the backend names them (the same rule as `IssueSnapshot.differences`). */
export function snapshotDifferences(seen: IssueSnapshot, now: IssueSnapshot): string[] {
  const sorted = (list: string[]) =>
    [...list]
      .map((item) => item.toLowerCase())
      .sort()
      .join('\n')
  const changed: string[] = []
  if (seen.title !== now.title) changed.push('title')
  if (seen.body !== now.body) changed.push('body')
  if (seen.state !== now.state) changed.push('state')
  if (sorted(seen.labels) !== sorted(now.labels)) changed.push('labels')
  if (sorted(seen.assignees) !== sorted(now.assignees)) changed.push('assignees')
  return changed
}
