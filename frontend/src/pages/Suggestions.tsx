import { Link, useNavigate, useSearchParams } from 'react-router'
import { useSuggestions } from '../api/hooks'
import { SUGGESTION_STATUSES, type SuggestionStatus } from '../api/types'
import { useWorkspaceContext } from '../components/Layout'
import { Box, ErrorNote, Loading, PageHead, PlainText, Status } from '../components/ui'
import { formatDateTime } from '../lib/format'

type Filter = SuggestionStatus | 'ALL'

export function Suggestions() {
  const workspace = useWorkspaceContext()
  const navigate = useNavigate()
  const [params, setParams] = useSearchParams()
  const filter = (params.get('status') ?? 'PENDING') as Filter
  const page = Number(params.get('page')) || 0

  const suggestions = useSuggestions(workspace.id, filter === 'ALL' ? '' : filter, page)
  const repoName = (id: number) => workspace.repositories.find((repo) => repo.id === id)?.name ?? String(id)

  function choose(next: Filter) {
    setParams(next === 'PENDING' ? {} : { status: next })
  }

  return (
    <>
      <PageHead
        eyebrow={workspace.name}
        title="Suggestions"
        lead="What agents would change. Open one to see what the agent saw and why, then approve or reject."
      />

      {suggestions.isPending ? <Loading /> : null}
      <ErrorNote error={suggestions.error} />

      <Box
        flush
        title={
          <span className="segmented" role="group" aria-label="Status">
            {(['PENDING', ...SUGGESTION_STATUSES.filter((status) => status !== 'PENDING'), 'ALL'] as Filter[]).map(
              (status) => (
                <button key={status} aria-pressed={filter === status} onClick={() => choose(status)}>
                  {status.toLowerCase()}
                </button>
              ),
            )}
          </span>
        }
        actions={
          suggestions.data ? (
            <span className="muted small">{suggestions.data.suggestions.length} on this page</span>
          ) : null
        }
      >
        {suggestions.data && suggestions.data.suggestions.length === 0 ? (
          <p className="blank">
            {filter === 'PENDING' ? (
              <>
                Nothing waits for a decision. <Link to={`/w/${workspace.id}/runs`}>Run an agent</Link> to get a
                suggestion.
              </>
            ) : (
              'No suggestions in this status.'
            )}
          </p>
        ) : null}

        {suggestions.data && suggestions.data.suggestions.length > 0 ? (
          <table className="table">
            <thead>
              <tr>
                <th>Issue</th>
                <th>Changes</th>
                <th>Agent</th>
                <th>Status</th>
                <th>Created</th>
              </tr>
            </thead>
            <tbody>
              {suggestions.data.suggestions.map((suggestion) => (
                <tr
                  key={suggestion.id}
                  className="is-link"
                  onClick={() => navigate(`/w/${workspace.id}/suggestions/${suggestion.id}`)}
                >
                  <td className="title-cell">
                    <Link to={`/w/${workspace.id}/suggestions/${suggestion.id}`}>
                      <PlainText>{suggestion.title}</PlainText>
                    </Link>
                    <div className="muted small">
                      {repoName(suggestion.repoId)}#{suggestion.issueNumber}
                    </div>
                  </td>
                  <td>
                    <span className="tags">
                      {suggestion.actions
                        .filter((action) => action.value)
                        .map((action, index) => (
                          <span
                            key={index}
                            className={`tag ${action.type === 'REMOVE_LABEL' ? 'tag--del' : action.type === 'ADD_LABEL' ? 'tag--add' : ''}`}
                          >
                            <PlainText>{action.type === 'SET_ASSIGNEE' ? `→ ${action.value}` : action.value}</PlainText>
                          </span>
                        ))}
                    </span>
                  </td>
                  <td className="mono">{suggestion.agent}</td>
                  <td>
                    <Status value={suggestion.status} />
                  </td>
                  <td className="nowrap muted">{formatDateTime(suggestion.createdAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : null}
      </Box>

      {suggestions.data && (page > 0 || suggestions.data.hasMore) ? (
        <div className="pager">
          <button
            className="btn btn--ghost btn--small"
            disabled={page === 0}
            onClick={() => setParams({ ...(filter === 'PENDING' ? {} : { status: filter }), page: String(page - 1) })}
          >
            Newer
          </button>
          <span>page {page + 1}</span>
          <button
            className="btn btn--ghost btn--small"
            disabled={!suggestions.data.hasMore}
            onClick={() => setParams({ ...(filter === 'PENDING' ? {} : { status: filter }), page: String(page + 1) })}
          >
            Older
          </button>
        </div>
      ) : null}
    </>
  )
}
