import { Link, Navigate, Route, Routes } from 'react-router'
import { useMe } from './api/hooks'
import { AccountLayout, lastWorkspaceId, RequireAuth, WorkspaceLayout } from './components/Layout'
import { Loading } from './components/ui'
import { Audit } from './pages/Audit'
import { NewWorkspace } from './pages/NewWorkspace'
import { SuggestionCard } from './pages/SuggestionCard'
import { Suggestions } from './pages/Suggestions'
import { Runs } from './pages/Runs'
import { Settings } from './pages/Settings'
import { SignIn } from './pages/SignIn'
import { Workspaces } from './pages/Workspaces'

/** `/`: to the workspace used last, or to the list if there is none yet. */
function Home() {
  const me = useMe()
  if (!me.data) return <Loading />
  const remembered = lastWorkspaceId()
  const target = me.data.workspaces.find((workspace) => workspace.id === remembered) ?? me.data.workspaces[0]
  return <Navigate to={target ? `/w/${target.id}` : '/workspaces'} replace />
}

function NotFound() {
  return (
    <div className="page page--narrow">
      <p className="eyebrow">404</p>
      <h1 className="title">No such page</h1>
      <p className="lead">
        <Link to="/">Back to the start</Link>
      </p>
    </div>
  )
}

export function App() {
  return (
    <Routes>
      <Route path="signin" element={<SignIn />} />
      <Route element={<RequireAuth />}>
        <Route index element={<Home />} />
        <Route element={<AccountLayout />}>
          <Route path="workspaces" element={<Workspaces />} />
          <Route path="workspaces/new" element={<NewWorkspace />} />
        </Route>
        <Route path="w/:wid" element={<WorkspaceLayout />}>
          <Route index element={<Suggestions />} />
          <Route path="suggestions/:id" element={<SuggestionCard />} />
          <Route path="runs" element={<Runs />} />
          <Route path="audit" element={<Audit />} />
          <Route path="settings" element={<Settings />} />
        </Route>
      </Route>
      <Route path="*" element={<NotFound />} />
    </Routes>
  )
}
