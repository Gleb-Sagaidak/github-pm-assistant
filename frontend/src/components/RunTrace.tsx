import { useRun } from '../api/hooks'
import type { Run, RunStep } from '../api/types'
import { formatDuration, formatMillis, formatTokens, prettyJson } from '../lib/format'
import { ErrorNote, Loading, PlainText } from './ui'

function StepLine({ step }: { step: RunStep }) {
  const isTool = step.type === 'TOOL'
  return (
    <details className="step">
      <summary>
        <span className="muted mono">{String(step.seq).padStart(2, '0')}</span>
        <span className="mono">{isTool ? 'tool' : 'model'}</span>
        <span>
          {isTool ? <span className="mono">{step.tool}</span> : 'call to the model'}
          {step.error ? <span className="step-error"> · failed</span> : null}
        </span>
        <span className="muted mono small">
          {!isTool && step.inputTokens !== null
            ? `${formatTokens(step.inputTokens)} in / ${formatTokens(step.outputTokens ?? 0)} out · `
            : ''}
          {formatMillis(step.durationMs)}
        </span>
      </summary>
      <div className="step-body">
        {isTool ? (
          <>
            <div>
              <div className="label">Arguments</div>
              <pre className="pre">{prettyJson(step.arguments)}</pre>
            </div>
            <div>
              <div className="label">Result</div>
              {/* The result can hold issue text. It is shown as the characters it is made of. */}
              <pre className="pre">{prettyJson(step.output)}</pre>
            </div>
          </>
        ) : (
          <p className="muted small">The model was asked for its next step.</p>
        )}
      </div>
    </details>
  )
}

/** The numbers of a run and its steps, one line each, opened for details. */
export function RunTraceView({ run }: { run: Run }) {
  return (
    <div>
      <p className="mono small muted" style={{ marginBottom: 12 }}>
        {run.model ? `${run.model} · ` : ''}
        {run.modelCalls} model call{run.modelCalls === 1 ? '' : 's'} · {formatTokens(run.inputTokens)} in /{' '}
        {formatTokens(run.outputTokens)} out
        {run.cacheReadTokens > 0 ? ` (${formatTokens(run.cacheReadTokens)} cached)` : ''} ·{' '}
        {formatDuration(run.startedAt, run.finishedAt)}
        {run.repeatedCalls > 0 ? ` · ${run.repeatedCalls} repeated call${run.repeatedCalls === 1 ? '' : 's'}` : ''}
      </p>
      {run.failure ? (
        <p className="step-error small" style={{ marginBottom: 12 }}>
          <span className="mono">{run.failure.reason}</span>
          {run.failure.detail ? (
            <>
              {' · '}
              <PlainText>{run.failure.detail}</PlainText>
            </>
          ) : null}
        </p>
      ) : null}
      {run.steps.length === 0 ? <p className="muted small">No steps were recorded.</p> : null}
      {run.steps.map((step) => (
        <StepLine key={step.seq} step={step} />
      ))}
    </div>
  )
}

/** The trace of one run, loaded when it is shown. */
export function RunTrace({
  workspaceId,
  runId,
  follow = false,
}: {
  workspaceId: string
  runId: string
  follow?: boolean
}) {
  const run = useRun(workspaceId, runId, follow)
  if (run.isPending) return <Loading what="Loading steps" />
  if (run.isError) return <ErrorNote error={run.error} />
  return <RunTraceView run={run.data} />
}
