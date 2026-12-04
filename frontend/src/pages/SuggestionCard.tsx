import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { useDecide, useSuggestion } from '../api/hooks'
import type { SuggestionDetail } from '../api/types'
import { useWorkspaceContext } from '../components/Layout'
import { SuggestionBody } from '../components/SuggestionBody'
import { RunTrace } from '../components/RunTrace'
import { Box, Button, ErrorNote, Loading, Note, PlainText, Status } from '../components/ui'
import { formatDateTime, issueUrl } from '../lib/format'

function Decision({ workspaceId, detail }: { workspaceId: string; detail: SuggestionDetail }) {
  const decide = useDecide(workspaceId, detail.id)
  const [comment, setComment] = useState('')
  const [confirming, setConfirming] = useState<'approve' | 'reject' | null>(null)

  if (detail.status === 'PENDING') {
    return (
      <Box
        title="Your decision"
        footer={
          confirming === null ? (
            <>
              <Button onClick={() => setConfirming('approve')}>Approve</Button>
              <Button variant="danger" onClick={() => setConfirming('reject')}>
                Reject
              </Button>
            </>
          ) : (
            <>
              <Button
                variant={confirming === 'approve' ? 'accent' : 'danger'}
                disabled={decide.isPending}
                onClick={() =>
                  decide.mutate({ outcome: confirming, comment }, { onSettled: () => setConfirming(null) })
                }
              >
                {decide.isPending ? 'Sending…' : confirming === 'approve' ? 'Yes, approve' : 'Yes, reject'}
              </Button>
              <Button variant="ghost" disabled={decide.isPending} onClick={() => setConfirming(null)}>
                Cancel
              </Button>
              <span className="muted">
                {confirming === 'approve'
                  ? 'This writes the changes to GitHub.'
                  : 'This closes the suggestion; nothing is written.'}
              </span>
            </>
          )
        }
      >
        <div className="field">
          <label className="label" htmlFor="decision-comment">
            Comment <span className="muted">(optional)</span>
          </label>
          <textarea
            id="decision-comment"
            maxLength={2000}
            value={comment}
            disabled={decide.isPending}
            onChange={(event) => setComment(event.target.value)}
          />
        </div>
        <ErrorNote error={decide.error} />
      </Box>
    )
  }

  return (
    <Box title="Decision">
      {detail.decision ? (
        <p>
          <strong>{detail.decision.outcome.toLowerCase()}</strong> by <strong>{detail.decision.decidedBy}</strong>,{' '}
          <span className="muted">{formatDateTime(detail.decision.decidedAt)}</span>
          {detail.decision.comment ? (
            <>
              <br />
              <span className="muted">
                <PlainText>{detail.decision.comment}</PlainText>
              </span>
            </>
          ) : null}
        </p>
      ) : null}
      {detail.status === 'APPROVED' ? (
        <p className="spinner" role="status">
          Applying the changes on GitHub
        </p>
      ) : null}
      {detail.status === 'APPLIED' ? (
        <Note>Applied {formatDateTime(detail.appliedAt)}. The result of each action is listed above.</Note>
      ) : null}
      {detail.status === 'FAILED' ? (
        <Note kind="error">
          The changes were not carried out, or not all of them. The result of each action is listed above; the audit
          trail says why.
        </Note>
      ) : null}
    </Box>
  )
}

export function SuggestionCard() {
  const { id = '' } = useParams()
  const workspace = useWorkspaceContext()
  const suggestion = useSuggestion(workspace.id, id)
  const [stepsOpen, setStepsOpen] = useState(false)

  if (suggestion.isPending) return <Loading />
  if (suggestion.isError) {
    return (
      <>
        <ErrorNote error={suggestion.error} />
        <p className="mb">
          <Link to={`/w/${workspace.id}`}>Back to suggestions</Link>
        </p>
      </>
    )
  }

  const detail = suggestion.data
  const repo = workspace.repositories.find((candidate) => candidate.id === detail.repoId)
  const title = detail.snapshot.title

  return (
    <>
      <p className="mb">
        <Link to={`/w/${workspace.id}`}>← Suggestions</Link>
      </p>
      <div className="head">
        <div style={{ minWidth: 0 }}>
          <div className="eyebrow">
            {repo ? `${repo.owner}/${repo.name}` : `repository ${detail.repoId}`} · issue #{detail.issueNumber} ·{' '}
            {detail.agent} agent · {formatDateTime(detail.createdAt)}
          </div>
          <h1 className="title plain" dir="auto">
            {detail.agent === 'triage'
              ? title || `Issue #${detail.issueNumber}`
              : `Suggestion for #${detail.issueNumber}`}
          </h1>
        </div>
        <div className="row">
          <Status value={detail.status} />
          {repo ? (
            <a
              className="btn btn--ghost btn--small"
              href={issueUrl(repo.owner, repo.name, detail.issueNumber)}
              target="_blank"
              rel="noreferrer noopener"
            >
              Issue on GitHub ↗
            </a>
          ) : null}
          <Link className="btn btn--ghost btn--small" to={`/w/${workspace.id}/audit?suggestionId=${detail.id}`}>
            Audit trail
          </Link>
        </div>
      </div>

      <SuggestionBody detail={detail} repo={repo} />

      <div style={{ marginTop: 24 }}>
        <Box
          title={
            <details
              className="fold"
              onToggle={(event) => setStepsOpen((event.currentTarget as HTMLDetailsElement).open)}
            >
              <summary>Agent steps</summary>
            </details>
          }
          flush
        >
          {stepsOpen ? (
            <div className="box-body">
              <RunTrace workspaceId={workspace.id} runId={detail.runId} />
            </div>
          ) : null}
        </Box>
        <Decision workspaceId={workspace.id} detail={detail} />
      </div>
    </>
  )
}
