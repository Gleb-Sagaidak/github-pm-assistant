import { useQueryClient } from '@tanstack/react-query'
import { useEffect } from 'react'
import { Link, Navigate, NavLink, Outlet, useNavigate, useOutletContext, useParams } from 'react-router'
import { api, ApiError } from '../api/client'
import { useMe, useWorkspace } from '../api/hooks'
import type { Me, Workspace } from '../api/types'
import { Button, ErrorNote, Loading, Note } from './ui'

const LAST_WORKSPACE = 'pm-assistant:last-workspace'

export function lastWorkspaceId(): string | null {
  try {
    return localStorage.getItem(LAST_WORKSPACE)
  } catch {
    return null
  }
}

/** Lets only a signed-in user through; everybody else is sent to the sign-in page. */
export function RequireAuth() {
  const me = useMe()
  if (me.isPending) return <Loading />
  if (me.isError) {
    return (
      <div className="page page--narrow">
        <ErrorNote error={me.error} />
      </div>
    )
  }
  if (me.data === null) return <Navigate to="/signin" replace />
  return <Outlet />
}

function Topbar({ me, workspaceId, nav }: { me: Me; workspaceId?: string; nav: boolean }) {
  const navigate = useNavigate()
  const client = useQueryClient()

  async function signOut() {
    try {
      await api.post('/logout')
    } finally {
      client.clear()
      navigate('/signin', { replace: true })
      // The session is gone; ask again so a stale answer cannot send the user back in.
      client.setQueryData(['me'], null)
    }
  }

  return (
    <>
      <header className="topbar">
        <Link to="/" className="logo">
          pm<span>/</span>assistant
        </Link>
        {me.workspaces.length > 0 ? (
          <select
            aria-label="Workspace"
            value={workspaceId ?? ''}
            onChange={(event) => {
              const value = event.target.value
              navigate(value === '__new' ? '/workspaces/new' : value === '__all' ? '/workspaces' : `/w/${value}`)
            }}
          >
            {workspaceId ? null : <option value="">Workspace…</option>}
            {me.workspaces.map((workspace) => (
              <option key={workspace.id} value={workspace.id}>
                {workspace.name}
              </option>
            ))}
            <option value="__all">All workspaces</option>
            <option value="__new">New workspace…</option>
          </select>
        ) : null}
        <span className="spacer" />
        <div className="who">
          {me.avatarUrl ? <img src={me.avatarUrl} alt="" /> : null}
          <span>{me.login}</span>
          <Button variant="link" small onClick={() => void signOut()}>
            Sign out
          </Button>
        </div>
      </header>
      {nav && workspaceId ? (
        <div className="tabs">
          <nav className="tabs-inner" aria-label="Sections">
            <NavLink to={`/w/${workspaceId}`} end>
              Suggestions
            </NavLink>
            <NavLink to={`/w/${workspaceId}/runs`}>Runs</NavLink>
            <NavLink to={`/w/${workspaceId}/audit`}>Audit</NavLink>
            <NavLink to={`/w/${workspaceId}/settings`}>Settings</NavLink>
          </nav>
        </div>
      ) : null}
    </>
  )
}

/** The pages that belong to the account and not to one workspace. */
export function AccountLayout() {
  const me = useMe()
  if (!me.data) return null
  return (
    <>
      <Topbar me={me.data} nav={false} />
      <main className="page">
        <Outlet />
      </main>
    </>
  )
}

interface WorkspaceContext {
  workspace: Workspace
}

export function useWorkspaceContext(): Workspace {
  return useOutletContext<WorkspaceContext>().workspace
}

/** Everything under {@code /w/:wid}: the header with the sections, and the workspace for the pages. */
export function WorkspaceLayout() {
  const { wid = '' } = useParams()
  const me = useMe()
  const workspace = useWorkspace(wid)

  useEffect(() => {
    if (workspace.data) {
      try {
        localStorage.setItem(LAST_WORKSPACE, workspace.data.id)
      } catch {
        // a browser without storage simply forgets the last workspace
      }
    }
  }, [workspace.data])

  if (!me.data) return null
  return (
    <>
      <Topbar me={me.data} workspaceId={wid} nav={workspace.isSuccess} />
      {workspace.data && !workspace.data.installationUsable ? (
        <div className="banner" role="alert">
          The GitHub App installation of <strong>{workspace.data.accountLogin}</strong> was removed or suspended, so
          agents cannot run here. Install it again on GitHub to continue.
        </div>
      ) : null}
      <main className="page">
        {workspace.isPending ? <Loading /> : null}
        {workspace.isError ? <WorkspaceError error={workspace.error} /> : null}
        {workspace.data ? <Outlet context={{ workspace: workspace.data } satisfies WorkspaceContext} /> : null}
      </main>
    </>
  )
}

function WorkspaceError({ error }: { error: unknown }) {
  if (error instanceof ApiError && error.status === 404) {
    return (
      <Note>
        This workspace does not exist, or it is not yours. <Link to="/workspaces">Your workspaces</Link>
      </Note>
    )
  }
  return <ErrorNote error={error} />
}
