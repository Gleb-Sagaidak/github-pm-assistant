import { useState } from 'react'
import type { ActionType, IssueSnapshot, SuggestionDetail } from '../api/types'
import { formatDateTime, issueUrl } from '../lib/format'
import { previewChanges, snapshotDifferences } from '../lib/preview'
import { Box, Note, PlainText, Status, Tags } from './ui'

const ACTION_NAME: Record<ActionType, string> = {
  ADD_LABEL: 'add label',
  REMOVE_LABEL: 'remove label',
  SET_ASSIGNEE: 'assign to',
}

export interface RepoLink {
  owner: string
  name: string
}

/** The issue as plain text: title, state, labels, people and the body, exactly as written. */
export function IssueText({ issue }: { issue: IssueSnapshot }) {
  return (
    <div>
      <h2 className="issue-title">
        <PlainText>{issue.title || '(no title)'}</PlainText>
      </h2>
      <div className="issue-meta">
        <span className={`status ${issue.state === 'open' ? 'status--APPLIED' : ''}`}>{issue.state}</span>
        <Tags values={issue.labels} />
        <span>
          Assigned to: {issue.assignees.length === 0 ? <span>nobody</span> : <Tags values={issue.assignees} />}
        </span>
      </div>
      {/* A hidden HTML comment in the body is visible here on purpose: it may be an attempt to steer the agent. */}
      <div className="issue-text">
        {issue.body.trim() ? <PlainText>{issue.body}</PlainText> : <span className="muted">(no description)</span>}
      </div>
    </div>
  )
}

const sameName = (a: string, b: string) => a.toLowerCase() === b.toLowerCase()

/** Marks a name as gone (struck, red) or new (green) when it is in the given list; names compare without case. */
function MarkedTags({ values, mark, kind }: { values: string[]; mark: string[]; kind: 'add' | 'del' }) {
  if (values.length === 0) return <span className="muted">—</span>
  return (
    <span className="tags">
      {values.map((value) => (
        <span key={value} className={`tag${mark.some((name) => sameName(name, value)) ? ` tag--${kind}` : ''}`}>
          <PlainText>{value}</PlainText>
        </span>
      ))}
    </span>
  )
}

/** One field of the preview: how it is now, and how it would be. */
function DiffRow({
  name,
  before,
  after,
  added,
  removed,
}: {
  name: string
  before: string[]
  after: string[]
  added: string[]
  removed: string[]
}) {
  return (
    <div className="diff-row">
      <span className="eyebrow">{name}</span>
      <div>
        <div className="diff-line">
          <span className="muted">before</span>
          <MarkedTags values={before} mark={removed} kind="del" />
        </div>
        <div className="diff-line">
          <span className="muted">after</span>
          <MarkedTags values={after} mark={added} kind="add" />
        </div>
      </div>
    </div>
  )
}

function StaleWarning({ detail }: { detail: SuggestionDetail }) {
  const [showNow, setShowNow] = useState(false)
  const current = detail.currentIssue
  if (!current?.changedSince) return null
  const changed = snapshotDifferences(detail.snapshot, current.issue)
  return (
    <div className="mb">
      <Note kind="warn">
        <strong>The issue changed after the agent looked at it</strong>
        {changed.length > 0 ? <> ({changed.join(', ')})</> : null}. The suggestion rests on the older text below. If you
        approve it, the changes will be refused as out of date.{' '}
        <button className="btn btn--link" onClick={() => setShowNow((value) => !value)}>
          {showNow ? 'Hide the current version' : 'Show the current version'}
        </button>
      </Note>
      {showNow ? (
        <Box title="Issue now">
          <IssueText issue={current.issue} />
        </Box>
      ) : null}
    </div>
  )
}

function ProgressPlaceholder() {
  // TODO(stage 5): the summary of an iteration — suggestions with links to their issues, inactive tasks, rejected
  // ones and suggested dependencies — goes here once the progress agent's API exists.
  return (
    <Note>
      <strong>Progress summary</strong>
      <br />
      This view is not available yet. The changes of this suggestion are listed on the right.
    </Note>
  )
}

/** Both columns of a suggestion: what the agent saw, and what it would change with the reason for each change. */
export function SuggestionBody({ detail, repo }: { detail: SuggestionDetail; repo?: RepoLink }) {
  const isTriage = detail.agent === 'triage'
  const preview = previewChanges(
    detail.snapshot,
    detail.actions.map((action) => ({ type: action.type, value: action.params.value })),
  )
  const evidence = Array.isArray(
    (detail.justification as { evidence_issue_numbers?: unknown } | null)?.evidence_issue_numbers,
  )
    ? (detail.justification as { evidence_issue_numbers: unknown[] }).evidence_issue_numbers.filter(
        (value): value is number => typeof value === 'number' && Number.isInteger(value),
      )
    : []

  return (
    <>
      <StaleWarning detail={detail} />
      {detail.currentIssue === null && detail.status === 'PENDING' ? (
        <p className="muted mb">
          GitHub could not be asked just now, so it is not known whether the issue changed since.
        </p>
      ) : null}

      <div className="cols">
        <section aria-label="Issue as the agent saw it">
          <Box title="Issue as the agent saw it" actions={<span className="muted small">snapshot</span>}>
            {isTriage ? (
              <>
                <IssueText issue={detail.snapshot} />
                <p className="muted small">Comments are not part of the snapshot.</p>
              </>
            ) : (
              <ProgressPlaceholder />
            )}
          </Box>
        </section>

        <section aria-label="Suggested changes">
          <Box title="What would change" actions={<span className="muted small">preview</span>}>
            <div className="diff">
              <DiffRow
                name="Labels"
                before={preview.labelsBefore}
                after={preview.labelsAfter}
                added={preview.labelsAdded}
                removed={preview.labelsRemoved}
              />
              <DiffRow
                name="Assignee"
                before={preview.assigneesBefore}
                after={preview.assigneesAfter}
                added={preview.assigneesAdded}
                removed={[]}
              />
            </div>
          </Box>

          <Box title="Actions and reasons" flush>
            {detail.actions.length === 0 ? <p className="blank">This suggestion has no actions.</p> : null}
            {detail.actions.map((action) => (
              <div className="box-row action" key={action.id}>
                <div className="action-head">
                  <span className="muted">{action.seq}.</span>
                  <span>{ACTION_NAME[action.type]}</span>
                  <span className="tag tag--solid">
                    <PlainText>{action.params.value ?? '—'}</PlainText>
                  </span>
                  {action.result ? <Status value={action.result.status} /> : null}
                </div>
                <p>
                  <PlainText>{action.justification}</PlainText>
                </p>
                {action.result ? (
                  <div className="result">
                    {formatDateTime(action.result.executedAt)}
                    {action.result.detail ? (
                      <>
                        {' · '}
                        <PlainText>{action.result.detail}</PlainText>
                      </>
                    ) : null}
                    {action.result.githubRequestId ? ` · request ${action.result.githubRequestId}` : ''}
                  </div>
                ) : null}
              </div>
            ))}
            {evidence.length > 0 ? (
              <div className="box-row small">
                <span className="muted">Based on similar issues: </span>
                {evidence.map((number, index) => (
                  <span key={number}>
                    {index > 0 ? ', ' : ''}
                    {repo ? (
                      <a href={issueUrl(repo.owner, repo.name, number)} target="_blank" rel="noreferrer noopener">
                        #{number}
                      </a>
                    ) : (
                      <span className="mono">#{number}</span>
                    )}
                  </span>
                ))}
              </div>
            ) : null}
          </Box>
        </section>
      </div>
    </>
  )
}
