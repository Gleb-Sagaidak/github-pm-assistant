import type { LabelView } from '../api/types'
import { toAssignments, validateRoles } from './roles'

function label(id: string, overrides: Partial<LabelView> = {}): LabelView {
  return {
    id,
    githubLabelId: 1,
    name: id,
    color: null,
    description: `${id} on GitHub`,
    role: null,
    roleSource: null,
    definition: null,
    priorityRank: null,
    removed: false,
    ...overrides,
  }
}

describe('validateRoles', () => {
  it('wants a rank on every priority and each rank only once', () => {
    const labels = [label('high'), label('low'), label('mid', { role: 'PRIORITY', priorityRank: 2 })]

    const problems = validateRoles(labels, {
      high: { role: 'PRIORITY', priorityRank: '2' },
      low: { role: 'PRIORITY', priorityRank: '' },
    })

    expect(problems.low).toMatch(/rank of 1 or more/)
    expect(problems.high).toMatch(/more than one/)
    expect(problems.mid).toMatch(/more than one/)
  })

  it('is satisfied by distinct ranks', () => {
    const labels = [label('high'), label('low')]

    expect(
      validateRoles(labels, {
        high: { role: 'PRIORITY', priorityRank: '1' },
        low: { role: 'PRIORITY', priorityRank: '2' },
      }),
    ).toEqual({})
  })

  it('leaves out a label that is gone from GitHub', () => {
    expect(validateRoles([label('old', { removed: true, role: 'PRIORITY' })], {})).toEqual({})
  })
})

describe('toAssignments', () => {
  it('sends only the rows that were edited and have a role', () => {
    const labels = [label('bug'), label('high'), label('untouched'), label('cleared')]

    expect(
      toAssignments(labels, {
        bug: { role: 'CATEGORY', definition: ' something is broken ' },
        high: { role: 'PRIORITY', priorityRank: '1' },
        cleared: { role: '' },
      }),
    ).toEqual([
      { labelId: 'bug', role: 'CATEGORY', definition: 'something is broken', priorityRank: null },
      { labelId: 'high', role: 'PRIORITY', definition: null, priorityRank: 1 },
    ])
  })
})
