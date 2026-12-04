import { Navigate } from 'react-router'
import { useMe } from '../api/hooks'
import { Box, ErrorNote } from '../components/ui'

export function SignIn() {
  const me = useMe()
  if (me.data) return <Navigate to="/" replace />
  return (
    <div className="signin">
      <div className="signin-box">
        <span className="brand">
          <span className="logo" />
        </span>
        <h1>Sign in to PM Assistant</h1>
        <Box>
          <p>
            Agents read the issues of your repositories and suggest labels and assignees. Nothing reaches GitHub until
            you approve it.
          </p>
          {me.isError ? <ErrorNote error={me.error} /> : null}
          {/* A plain link, not a fetch: the browser has to leave for GitHub and come back. */}
          <a className="btn" href="/oauth2/authorization/github">
            Sign in with GitHub
          </a>
        </Box>
      </div>
    </div>
  )
}
