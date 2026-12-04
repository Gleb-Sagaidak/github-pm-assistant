import { Link, useNavigate } from 'react-router'
import { useWorkspaces } from '../api/hooks'
import { Box, ErrorNote, Loading, PageHead } from '../components/ui'
import { formatDateTime } from '../lib/format'

export function Workspaces() {
  const navigate = useNavigate()
  const workspaces = useWorkspaces()

  return (
    <>
      <PageHead
        eyebrow="Account"
        title="Workspaces"
        lead="A workspace is one GitHub account, some of its repositories and, if you like, one board. Only you can see yours."
        actions={
          <Link className="btn" to="/workspaces/new">
            Create workspace
          </Link>
        }
      />
      {workspaces.isPending ? <Loading /> : null}
      <ErrorNote error={workspaces.error} />
      {workspaces.data && workspaces.data.length === 0 ? (
        <Box>
          <p className="blank">
            You have no workspaces yet. <Link to="/workspaces/new">Connect a GitHub account</Link> to create one.
          </p>
        </Box>
      ) : null}
      {workspaces.data && workspaces.data.length > 0 ? (
        <Box flush>
          <table className="table">
            <thead>
              <tr>
                <th>Name</th>
                <th>Account</th>
                <th>Repositories</th>
                <th>Label roles</th>
                <th>Your role</th>
                <th>Created</th>
              </tr>
            </thead>
            <tbody>
              {workspaces.data.map((workspace) => {
                const confirmed = workspace.repositories.filter((repo) => repo.labelsConfirmed).length
                return (
                  <tr key={workspace.id} className="is-link" onClick={() => navigate(`/w/${workspace.id}`)}>
                    <td>
                      <Link to={`/w/${workspace.id}`}>{workspace.name}</Link>
                    </td>
                    <td className="mono">
                      {workspace.accountLogin}
                      {workspace.installationUsable ? null : <span className="muted"> · installation gone</span>}
                    </td>
                    <td>{workspace.repositories.map((repo) => repo.name).join(', ')}</td>
                    <td className="mono">
                      {confirmed}/{workspace.repositories.length} confirmed
                    </td>
                    <td>owner</td>
                    <td className="nowrap">{formatDateTime(workspace.createdAt)}</td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </Box>
      ) : null}
    </>
  )
}
