import { previewChanges, snapshotDifferences, summarizeActions } from './preview'

const issue = { labels: ['area: backend', 'Feature'], assignees: ['bob'] }

describe('previewChanges', () => {
  it('adds, removes and assigns in order', () => {
    const preview = previewChanges(issue, [
      { type: 'ADD_LABEL', value: 'bug' },
      { type: 'REMOVE_LABEL', value: 'feature' },
      { type: 'SET_ASSIGNEE', value: 'alice' },
    ])

    expect(preview.labelsAfter).toEqual(['area: backend', 'bug'])
    expect(preview.labelsAdded).toEqual(['bug'])
    expect(preview.labelsRemoved).toEqual(['feature'])
    expect(preview.assigneesAfter).toEqual(['bob', 'alice'])
  })

  it('leaves alone what is already so, and does not tell names apart by case', () => {
    const preview = previewChanges(issue, [
      { type: 'ADD_LABEL', value: 'AREA: BACKEND' },
      { type: 'REMOVE_LABEL', value: 'not there' },
      { type: 'SET_ASSIGNEE', value: 'BOB' },
    ])

    expect(preview.labelsAfter).toEqual(issue.labels)
    expect(preview.labelsAdded).toEqual([])
    expect(preview.assigneesAdded).toEqual([])
  })

  it('does not change the issue it was given', () => {
    previewChanges(issue, [{ type: 'ADD_LABEL', value: 'bug' }])

    expect(issue.labels).toEqual(['area: backend', 'Feature'])
  })
})

describe('summarizeActions', () => {
  it('writes one short line', () => {
    expect(
      summarizeActions([
        { type: 'ADD_LABEL', value: 'bug' },
        { type: 'REMOVE_LABEL', value: 'feature' },
        { type: 'SET_ASSIGNEE', value: 'alice' },
      ]),
    ).toBe('+bug, −feature, → alice')
  })
})

describe('snapshotDifferences', () => {
  const seen = { title: 'A', body: 'b', state: 'open' as const, labels: ['x', 'y'], assignees: [] }

  it('is empty for the same issue, whatever the order of the labels', () => {
    expect(snapshotDifferences(seen, { ...seen, labels: ['Y', 'x'] })).toEqual([])
  })

  it('names the parts that differ', () => {
    expect(snapshotDifferences(seen, { ...seen, body: 'c', state: 'closed', assignees: ['z'] })).toEqual([
      'body',
      'state',
      'assignees',
    ])
  })
})
