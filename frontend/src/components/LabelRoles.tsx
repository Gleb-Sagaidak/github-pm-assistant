import { useState } from 'react'
import { useAssignRoles, useConfirmRoles, useLabels, useSuggestRoles, useSyncLabels } from '../api/hooks'
import type { LabelRole, LabelView, RepositoryOfWorkspace } from '../api/types'
import { formatDateTime } from '../lib/format'
import { effectiveRole, toAssignments, validateRoles, type Edits, type RoleEdit } from '../lib/roles'
import { Box, Button, ErrorNote, Loading, Note, PlainText } from './ui'

const ROLES: LabelRole[] = ['CATEGORY', 'PRIORITY', 'TOPIC', 'IGNORE']

const MEANING: Record<LabelRole, string> = {
  CATEGORY: 'the kind of issue, one per issue',
  PRIORITY: 'urgency, ranked, one per issue',
  TOPIC: 'the area, any number',
  IGNORE: 'agents leave it alone',
}

/** Wording of where a role came from; only a model's guess needs the team lead's attention. */
function source(label: LabelView): string | null {
  if (label.role === null) return null
  if (label.roleSource === 'LLM') return 'suggested'
  if (label.roleSource === 'DEV_SEED') return 'seeded'
  return null
}

/**
 * The roles of the labels of one repository: the table where a team lead tells agents what each label means.
 * Edits stay in the page until they are saved. Confirming saves what is edited and then confirms; until a
 * repository is confirmed no agent works on it.
 */
export function LabelRoles({ workspaceId, repository }: { workspaceId: string; repository: RepositoryOfWorkspace }) {
  const labels = useLabels(workspaceId, repository.repositoryId)
  const assign = useAssignRoles(workspaceId, repository.repositoryId)
  const confirm = useConfirmRoles(workspaceId, repository.repositoryId)
  const suggest = useSuggestRoles(workspaceId, repository.repositoryId)
  const sync = useSyncLabels(workspaceId, repository.repositoryId)
  const [edits, setEdits] = useState<Edits>({})
  const [message, setMessage] = useState<string | null>(null)

  if (labels.isPending) return <Loading what="Loading labels" />
  if (labels.isError) return <ErrorNote error={labels.error} />

  const data = labels.data
  const problems = validateRoles(data.labels, edits)
  const dirty = Object.keys(edits).length > 0
  const busy = assign.isPending || confirm.isPending || suggest.isPending || sync.isPending
  const withoutRole = data.labels.filter((label) => !label.removed && label.role === null && !edits[label.id]?.role)
  const removed = data.labels.filter((label) => label.removed)
  const failure = assign.error ?? confirm.error ?? suggest.error ?? sync.error

  function edit(label: LabelView, change: RoleEdit) {
    setMessage(null)
    setEdits((all) => ({ ...all, [label.id]: { ...all[label.id], ...change } }))
  }

  function setRole(label: LabelView, role: LabelRole | '') {
    // The fields that do not belong to the role are dropped, so the server is not sent a rank for a topic.
    edit(label, { role, ...(role === 'PRIORITY' ? {} : { priorityRank: '' }) })
  }

  async function save() {
    const body = toAssignments(data.labels, edits)
    if (body.length > 0) await assign.mutateAsync(body)
    setEdits({})
  }

  async function saveClicked() {
    setMessage(null)
    await save()
    setMessage('Saved. The roles need to be confirmed again.')
  }

  async function confirmClicked() {
    setMessage(null)
    await save()
    await confirm.mutateAsync()
    setMessage('Confirmed. Agents may work on this repository now.')
  }

  async function suggestClicked() {
    setMessage(null)
    const result = await suggest.mutateAsync()
    setEdits({})
    setMessage(
      `The model suggested roles for ${result.applied} label${result.applied === 1 ? '' : 's'}` +
        (result.skipped ? ` and was not used for ${result.skipped}` : '') +
        '. Read them before you confirm.',
    )
  }

  async function syncClicked() {
    setMessage(null)
    const result = await sync.mutateAsync()
    setMessage(`Labels reloaded from GitHub: ${result.added} new, ${result.updated} changed, ${result.removed} gone.`)
  }

  return (
    <div>
      <Box
        flush
        title={
          <span className="row">
            <span>{data.repository}</span>
            <span className={`status status--${data.confirmed ? 'APPLIED' : 'PENDING'}`}>
              {data.confirmed ? 'roles confirmed' : 'roles not confirmed'}
            </span>
            <span className="muted small" style={{ fontWeight: 400 }}>
              labels loaded {formatDateTime(data.labelsSyncedAt)}
            </span>
          </span>
        }
        actions={
          <>
            <Button variant="ghost" small disabled={busy} onClick={() => void syncClicked().catch(() => undefined)}>
              Reload labels from GitHub
            </Button>
            <Button variant="ghost" small disabled={busy} onClick={() => void suggestClicked().catch(() => undefined)}>
              {suggest.isPending ? 'Asking the model…' : 'Suggest roles'}
            </Button>
          </>
        }
        footer={
          <>
            <Button
              variant="ghost"
              disabled={!dirty || busy || Object.keys(problems).length > 0}
              onClick={() => void saveClicked().catch(() => undefined)}
            >
              Save roles
            </Button>
            <Button
              disabled={busy || Object.keys(problems).length > 0 || (data.confirmed && !dirty)}
              onClick={() => void confirmClicked().catch(() => undefined)}
            >
              {dirty ? 'Save and confirm' : 'Confirm roles'}
            </Button>
            {dirty ? <span className="muted small">unsaved changes</span> : null}
          </>
        }
      >
        {!data.confirmed ? (
          <Note kind="warn">
            Until you confirm the roles, triage is unavailable for this repository.
            {withoutRole.length > 0
              ? ` ${withoutRole.length} label${withoutRole.length === 1 ? ' has' : 's have'} no role yet and will be treated as ignored.`
              : ''}
          </Note>
        ) : null}
        {removed.length > 0 ? (
          <Note>
            {removed.length} label{removed.length === 1 ? ' is' : 's are'} no longer on GitHub:{' '}
            {removed.map((label) => label.name).join(', ')}.
          </Note>
        ) : null}

        {data.labels.length === 0 ? (
          <p className="blank">This repository has no labels on GitHub.</p>
        ) : (
          <table className="table roles">
            <thead>
              <tr>
                <th>Label</th>
                <th>Role</th>
                <th>What it means</th>
                <th>Rank</th>
              </tr>
            </thead>
            <tbody>
              {data.labels.map((label) => {
                const current = effectiveRole(label, edits[label.id])
                const origin = edits[label.id] ? null : source(label)
                return (
                  <tr key={label.id} className={label.removed ? 'is-removed' : undefined}>
                    <td style={{ minWidth: 170 }}>
                      <span
                        className="swatch"
                        style={{ background: label.color ? `#${label.color}` : 'transparent' }}
                      />
                      <span className="mono label-name">
                        <PlainText>{label.name}</PlainText>
                      </span>
                      {label.removed ? <span className="muted small"> · gone</span> : null}
                      {!label.removed && label.role === null && !edits[label.id]?.role ? (
                        <span className="dot" title="no role yet" style={{ marginLeft: 8 }} />
                      ) : null}
                      {label.description ? (
                        <div className="muted small">
                          <PlainText>{label.description}</PlainText>
                        </div>
                      ) : null}
                    </td>
                    <td className="nowrap">
                      <select
                        aria-label={`Role of ${label.name}`}
                        value={current.role}
                        disabled={label.removed || busy}
                        onChange={(event) => setRole(label, event.target.value as LabelRole | '')}
                      >
                        <option value="">no role</option>
                        {ROLES.map((role) => (
                          <option key={role} value={role} title={MEANING[role]}>
                            {role.toLowerCase()}
                          </option>
                        ))}
                      </select>
                      {origin ? <div className="muted small">{origin}</div> : null}
                    </td>
                    <td style={{ width: '36%' }}>
                      {current.role === 'CATEGORY' || current.role === 'PRIORITY' || current.role === 'TOPIC' ? (
                        <input
                          className="input input--wide"
                          aria-label={`Meaning of ${label.name}`}
                          placeholder={label.description ?? 'what this label means'}
                          value={current.definition}
                          disabled={busy}
                          onChange={(event) => edit(label, { definition: event.target.value })}
                        />
                      ) : (
                        <span className="muted small">{current.role ? MEANING[current.role] : ''}</span>
                      )}
                    </td>
                    <td>
                      {current.role === 'PRIORITY' ? (
                        <>
                          <input
                            className="input input--number"
                            type="number"
                            min={1}
                            aria-label={`Rank of ${label.name}`}
                            value={current.priorityRank}
                            disabled={busy}
                            onChange={(event) => edit(label, { priorityRank: event.target.value })}
                          />
                          {problems[label.id] ? <div className="problem">{problems[label.id]}</div> : null}
                        </>
                      ) : null}
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        )}

        <ErrorNote error={failure} />
        {message && !failure ? <Note>{message}</Note> : null}
      </Box>
    </div>
  )
}
