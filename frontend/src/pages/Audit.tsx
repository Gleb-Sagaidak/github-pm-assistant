import { Fragment, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { useAudit } from '../api/hooks'
import { AUDIT_EVENT_TYPES, type AuditFilter } from '../api/types'
import { useWorkspaceContext } from '../components/Layout'
import { Box, Button, ErrorNote, Loading, PageHead } from '../components/ui'
import { formatDateTime, prettyJson, shortId } from '../lib/format'

export function Audit() {
  const workspace = useWorkspaceContext()
  const [params, setParams] = useSearchParams()
  const [openId, setOpenId] = useState<number | null>(null)

  const filter: AuditFilter = {
    type: params.get('type') ?? undefined,
    issue: params.get('issue') ?? undefined,
    suggestionId: params.get('suggestionId') ?? undefined,
    runId: params.get('runId') ?? undefined,
    from: params.get('from') ?? undefined,
    to: params.get('to') ?? undefined,
    page: Number(params.get('page')) || 0,
  }
  const audit = useAudit(workspace.id, filter)

  function change(key: string, value: string) {
    const next = new URLSearchParams(params)
    if (value) next.set(key, value)
    else next.delete(key)
    next.delete('page')
    setParams(next)
  }

  function goTo(page: number) {
    const next = new URLSearchParams(params)
    if (page > 0) next.set('page', String(page))
    else next.delete('page')
    setParams(next)
  }

  const filtered = ['type', 'issue', 'suggestionId', 'runId', 'from', 'to'].some((key) => params.has(key))

  return (
    <>
      <PageHead
        eyebrow={workspace.name}
        title="Audit"
        lead="Every step of every run and every decision, oldest first. Events cannot be changed or removed."
      />

      <Box className="mb">
        <div className="filters">
          <div>
            <label className="label" htmlFor="audit-type">
              Type
            </label>
            <select id="audit-type" value={filter.type ?? ''} onChange={(event) => change('type', event.target.value)}>
              <option value="">all</option>
              {AUDIT_EVENT_TYPES.map((type) => (
                <option key={type} value={type}>
                  {type.toLowerCase().replaceAll('_', ' ')}
                </option>
              ))}
            </select>
          </div>
          <div>
            <label className="label" htmlFor="audit-issue">
              Issue
            </label>
            <input
              id="audit-issue"
              className="input input--number"
              inputMode="numeric"
              value={filter.issue ?? ''}
              placeholder="12"
              onChange={(event) => change('issue', event.target.value.replace(/\D/g, ''))}
            />
          </div>
          <div>
            <label className="label" htmlFor="audit-from">
              From
            </label>
            <input
              id="audit-from"
              className="input"
              type="date"
              value={filter.from ?? ''}
              onChange={(event) => change('from', event.target.value)}
            />
          </div>
          <div>
            <label className="label" htmlFor="audit-to">
              To
            </label>
            <input
              id="audit-to"
              className="input"
              type="date"
              value={filter.to ?? ''}
              onChange={(event) => change('to', event.target.value)}
            />
          </div>
          {filter.suggestionId ? (
            <div>
              <span className="label">Suggestion</span>
              <Button variant="ghost" small onClick={() => change('suggestionId', '')}>
                {shortId(filter.suggestionId)} ✕
              </Button>
            </div>
          ) : null}
          {filter.runId ? (
            <div>
              <span className="label">Run</span>
              <Button variant="ghost" small onClick={() => change('runId', '')}>
                {shortId(filter.runId)} ✕
              </Button>
            </div>
          ) : null}
          {filtered ? (
            <Button variant="link" small onClick={() => setParams({})}>
              Clear filters
            </Button>
          ) : null}
        </div>
      </Box>

      {audit.isPending ? <Loading /> : null}
      <ErrorNote error={audit.error} />
      {audit.data && audit.data.events.length === 0 ? (
        <Box>
          <p className="blank">No events{filtered ? ' match these filters' : ' yet'}.</p>
        </Box>
      ) : null}

      {audit.data && audit.data.events.length > 0 ? (
        <Box flush>
          <table className="table">
            <thead>
              <tr>
                <th>When</th>
                <th>Event</th>
                <th>By</th>
                <th>Issue</th>
                <th>Run</th>
                <th>Suggestion</th>
              </tr>
            </thead>
            <tbody>
              {audit.data.events.map((event) => (
                <Fragment key={event.id}>
                  <tr className="is-link" onClick={() => setOpenId(openId === event.id ? null : event.id)}>
                    <td className="nowrap">{formatDateTime(event.occurredAt)}</td>
                    <td className="mono small">{event.type.toLowerCase().replaceAll('_', ' ')}</td>
                    <td className="mono small">{event.actor ?? 'system'}</td>
                    <td className="mono small">{event.issueNumber !== null ? `#${event.issueNumber}` : ''}</td>
                    <td className="mono small" onClick={(e) => e.stopPropagation()}>
                      {event.runId ? (
                        <Link to={`/w/${workspace.id}/audit?runId=${event.runId}`}>{shortId(event.runId)}</Link>
                      ) : (
                        ''
                      )}
                    </td>
                    <td className="mono small" onClick={(e) => e.stopPropagation()}>
                      {event.suggestionId ? (
                        <Link to={`/w/${workspace.id}/suggestions/${event.suggestionId}`}>
                          {shortId(event.suggestionId)}
                        </Link>
                      ) : (
                        ''
                      )}
                    </td>
                  </tr>
                  {openId === event.id ? (
                    <tr className="detail">
                      <td colSpan={6}>
                        {/* The payload can carry text from an issue or a model: shown as characters only. */}
                        <pre className="pre">{prettyJson(event.payload)}</pre>
                      </td>
                    </tr>
                  ) : null}
                </Fragment>
              ))}
            </tbody>
          </table>
        </Box>
      ) : null}

      {audit.data && ((filter.page ?? 0) > 0 || audit.data.hasMore) ? (
        <div className="pager">
          <Button
            variant="ghost"
            small
            disabled={(filter.page ?? 0) === 0}
            onClick={() => goTo((filter.page ?? 0) - 1)}
          >
            Earlier
          </Button>
          <span>page {(filter.page ?? 0) + 1}</span>
          <Button variant="ghost" small disabled={!audit.data.hasMore} onClick={() => goTo((filter.page ?? 0) + 1)}>
            Later
          </Button>
        </div>
      ) : null}
    </>
  )
}
