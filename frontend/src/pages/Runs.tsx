import { Fragment, useState } from 'react'
import { Link } from 'react-router'
import { useRun, useRuns, useStartTriage } from '../api/hooks'
import { progressAgentAvailable } from '../api/progress'
import { useWorkspaceContext } from '../components/Layout'
import { RunTraceView } from '../components/RunTrace'
import { Box, Button, ErrorNote, Loading, Note, PageHead, Section, Status } from '../components/ui'
import { formatDateTime, formatDuration, formatTokens } from '../lib/format'

function RunDetail({ workspaceId, runId }: { workspaceId: string; runId: string }) {
  const run = useRun(workspaceId, runId, true)
  if (run.isPending) return <Loading what="Loading steps" />
  if (run.isError) return <ErrorNote error={run.error} />
  return (
    <div style={{ padding: '4px 0 4px 0' }}>
      <RunTraceView run={run.data} />
      {run.data.suggestionId ? (
        <p style={{ marginTop: 14 }}>
          <Link to={`/w/${workspaceId}/suggestions/${run.data.suggestionId}`}>Open the suggestion →</Link>
        </p>
      ) : null}
      <p className="small" style={{ marginTop: 8 }}>
        <Link to={`/w/${workspaceId}/audit?runId=${runId}`}>Audit trail of this run</Link>
      </p>
    </div>
  )
}

export function Runs() {
  const workspace = useWorkspaceContext()
  const runs = useRuns(workspace.id)
  const start = useStartTriage(workspace.id)

  const ready = workspace.repositories.filter((repo) => repo.labelsConfirmed)
  const [repoId, setRepoId] = useState<number | ''>('')
  const [issue, setIssue] = useState('')
  const [openId, setOpenId] = useState<string | null>(null)
  const [alreadyRunning, setAlreadyRunning] = useState(false)

  const selected = repoId === '' ? ready[0]?.id : repoId
  const issueNumber = Number(issue)
  const valid = selected !== undefined && Number.isInteger(issueNumber) && issueNumber > 0
  const repoName = (id: number | null) => workspace.repositories.find((repo) => repo.id === id)?.name ?? '—'

  function submit() {
    if (!valid) return
    setAlreadyRunning(false)
    start.mutate(
      { repoId: selected, issueNumber },
      {
        onSuccess: (accepted) => {
          setOpenId(accepted.runId)
          setAlreadyRunning(accepted.alreadyRunning)
        },
      },
    )
  }

  return (
    <>
      <PageHead
        eyebrow={workspace.name}
        title="Runs"
        lead="Start an agent by hand and follow what it does. A finished triage becomes a suggestion."
      />

      <Section title="Triage one issue">
        {ready.length === 0 ? (
          <Note kind="warn">
            No repository has confirmed label roles yet, and agents do not work without them.{' '}
            <Link to={`/w/${workspace.id}/settings`}>Review the labels</Link>
          </Note>
        ) : (
          <Box>
            <form
              className="row"
              style={{ alignItems: 'flex-end' }}
              onSubmit={(event) => {
                event.preventDefault()
                submit()
              }}
            >
              <div>
                <label className="label" htmlFor="run-repo">
                  Repository
                </label>
                <select
                  id="run-repo"
                  value={selected ?? ''}
                  onChange={(event) => setRepoId(Number(event.target.value))}
                >
                  {workspace.repositories.map((repo) => (
                    <option key={repo.id} value={repo.id} disabled={!repo.labelsConfirmed}>
                      {repo.owner}/{repo.name}
                      {repo.labelsConfirmed ? '' : ' (roles not confirmed)'}
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label className="label" htmlFor="run-issue">
                  Issue number
                </label>
                <input
                  id="run-issue"
                  className="input input--number"
                  inputMode="numeric"
                  value={issue}
                  placeholder="12"
                  onChange={(event) => setIssue(event.target.value.replace(/D/g, ''))}
                />
              </div>
              <Button type="submit" disabled={!valid || start.isPending || !workspace.installationUsable}>
                {start.isPending ? 'Starting…' : 'Run triage'}
              </Button>
            </form>
          </Box>
        )}
        <ErrorNote error={start.error} />
        {start.data ? (
          <Note>
            {alreadyRunning ? 'This issue is already being triaged; showing that run.' : 'Run started.'} It appears in
            the list below.
          </Note>
        ) : null}
      </Section>

      <Section title="Iteration progress">
        <Box>
          <div className="row">
            {/* Stub: the progress agent has no API yet (see api/progress.ts). */}
            <Button variant="ghost" disabled={!progressAgentAvailable}>
              Check the progress of the iteration
            </Button>
            <span className="muted">Not available yet.</span>
          </div>
        </Box>
      </Section>

      <Section title="Latest runs">
        {runs.isPending ? <Loading /> : null}
        <ErrorNote error={runs.error} />
        <Box flush>
          {runs.data && runs.data.length === 0 ? <p className="blank">No runs yet.</p> : null}
          {runs.data && runs.data.length > 0 ? (
            <table className="table">
              <thead>
                <tr>
                  <th>Target</th>
                  <th>Agent</th>
                  <th>Status</th>
                  <th>Why it failed</th>
                  <th>Started</th>
                  <th className="num">Tokens</th>
                  <th className="num">Time</th>
                </tr>
              </thead>
              <tbody>
                {runs.data.map((run) => (
                  <Fragment key={run.id}>
                    <tr className="is-link" onClick={() => setOpenId(openId === run.id ? null : run.id)}>
                      <td className="mono">
                        {run.issueNumber !== null
                          ? `${repoName(run.repoId)}#${run.issueNumber}`
                          : run.repoId !== null
                            ? repoName(run.repoId)
                            : '—'}
                      </td>
                      <td className="mono">{run.agent}</td>
                      <td>
                        <Status value={run.status} />
                      </td>
                      <td className="mono">{run.failureReason ?? ''}</td>
                      <td className="nowrap muted">{formatDateTime(run.startedAt)}</td>
                      <td className="num">{formatTokens(run.inputTokens + run.outputTokens)}</td>
                      <td className="num">{formatDuration(run.startedAt, run.finishedAt)}</td>
                    </tr>
                    {openId === run.id ? (
                      <tr className="detail">
                        <td colSpan={7}>
                          <RunDetail workspaceId={workspace.id} runId={run.id} />
                        </td>
                      </tr>
                    ) : null}
                  </Fragment>
                ))}
              </tbody>
            </table>
          ) : null}
        </Box>
      </Section>
    </>
  )
}
