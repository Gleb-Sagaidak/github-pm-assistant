import { useState, type ReactNode } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import {
  useCreateWorkspace,
  useInstallations,
  useInstallUrl,
  useProjectChoices,
  useRepositoryChoices,
} from '../api/hooks'
import type { Unavailable } from '../api/types'
import { Box, Button, ErrorNote, Loading, Note, PageHead } from '../components/ui'

const WHY: Record<Unavailable, string> = {
  ALREADY_IN_A_WORKSPACE: 'in another workspace',
  NEEDS_MAINTAIN_ROLE: 'needs maintain role',
}

const NO_BOARD: Record<string, string> = {
  PERSONAL_ACCOUNT: 'Boards exist only on organizations, so a personal account has none to choose.',
  PROJECTS_NOT_AVAILABLE:
    'The App cannot read the boards of this installation. Give it the Projects permission on GitHub, or go on without a board.',
}

function Step({
  no,
  title,
  hint,
  locked,
  children,
}: {
  no: number
  title: string
  hint?: string
  locked?: boolean
  children: ReactNode
}) {
  return (
    <section className={`step-box${locked ? ' is-locked' : ''}`} aria-disabled={locked}>
      <Box
        flush
        title={
          <span>
            <span className="step-no">{no}</span>
            {title}
          </span>
        }
      >
        {hint ? <p className="muted box-row">{hint}</p> : null}
        {children}
      </Box>
    </section>
  )
}

/** Connecting a team lead: installation, repositories, board, name. The label roles follow on the settings page. */
export function NewWorkspace() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const fromSetup = Number(params.get('installation_id')) || null
  const pending = params.get('pending') === 'true'

  const [installationId, setInstallationId] = useState<number | null>(fromSetup)
  const [repoIds, setRepoIds] = useState<number[]>([])
  const [projectNumber, setProjectNumber] = useState<number | null>(null)
  const [name, setName] = useState('')

  const installUrl = useInstallUrl()
  const installations = useInstallations()
  const repositories = useRepositoryChoices(installationId)
  const projects = useProjectChoices(installationId)
  const create = useCreateWorkspace()

  const chosen = installations.data?.find((installation) => installation.id === installationId)

  function chooseInstallation(id: number) {
    setInstallationId(id)
    setRepoIds([])
    setProjectNumber(null)
    const account = installations.data?.find((installation) => installation.id === id)?.accountLogin
    if (account && !name) setName(account)
  }

  function submit() {
    if (installationId === null) return
    create.mutate(
      { name: name.trim(), installationId, repoIds, projectNumber },
      // Step 5, the roles of the labels, is the first thing the settings page shows.
      { onSuccess: (workspace) => navigate(`/w/${workspace.id}/settings?welcome=1`) },
    )
  }

  const ready = installationId !== null && repoIds.length > 0 && name.trim().length > 0

  return (
    <div className="stack" style={{ maxWidth: 760 }}>
      <PageHead
        eyebrow="New workspace"
        title="Connect your repositories"
        lead="Four choices here. Then you review what your labels mean, so agents use your scheme and not a guessed one."
      />

      {pending ? (
        <Note kind="warn">
          The installation waits for an owner of the organization to approve it. Come back when they have.
        </Note>
      ) : null}

      <Step no={1} title="GitHub account" hint="The account the App is installed on.">
        {installations.isPending ? (
          <div className="box-row">
            <Loading />
          </div>
        ) : null}
        {installations.error ? (
          <div className="box-row">
            <ErrorNote error={installations.error} />
          </div>
        ) : null}
        {installations.data?.length === 0 ? (
          <p className="muted box-row">The App is not installed on any account you can use yet.</p>
        ) : null}
        {installations.data?.map((installation) => (
          <label key={installation.id} className={`choice${installation.suspended ? ' is-off' : ''}`}>
            <input
              type="radio"
              name="installation"
              checked={installationId === installation.id}
              disabled={installation.suspended}
              onChange={() => chooseInstallation(installation.id)}
            />
            <span className="mono">{installation.accountLogin}</span>
            <span className="muted small">{installation.accountType.toLowerCase()}</span>
            {installation.suspended ? <span className="why">suspended</span> : null}
          </label>
        ))}
        <div className="box-footer">
          {installUrl.data ? (
            <a className="btn btn--ghost btn--small" href={installUrl.data.url}>
              Install the App on an account
            </a>
          ) : null}
          <Button variant="link" small onClick={() => void installations.refetch()}>
            Reload the list
          </Button>
        </div>
      </Step>

      <Step
        no={2}
        title="Repositories"
        hint="You need the maintain role on a repository, and it can be in one workspace only."
        locked={installationId === null}
      >
        {repositories.isFetching && !repositories.data ? (
          <div className="box-row">
            <Loading />
          </div>
        ) : null}
        {repositories.error ? (
          <div className="box-row">
            <ErrorNote error={repositories.error} />
          </div>
        ) : null}
        {repositories.data?.length === 0 ? (
          <p className="muted box-row">This installation has no repositories.</p>
        ) : null}
        {repositories.data?.map((repo) => (
          <label key={repo.id} className={`choice${repo.selectable ? '' : ' is-off'}`}>
            <input
              type="checkbox"
              checked={repoIds.includes(repo.id)}
              disabled={!repo.selectable}
              onChange={(event) =>
                setRepoIds((ids) => (event.target.checked ? [...ids, repo.id] : ids.filter((id) => id !== repo.id)))
              }
            />
            <span className="mono">
              {repo.owner}/{repo.name}
            </span>
            {repo.isPrivate ? <span className="tag">private</span> : null}
            {repo.unavailable ? <span className="why">{WHY[repo.unavailable]}</span> : null}
          </label>
        ))}
      </Step>

      <Step
        no={3}
        title="Board"
        hint="Optional. A Projects board lets agents read iterations."
        locked={installationId === null}
      >
        {projects.isFetching && !projects.data ? (
          <div className="box-row">
            <Loading />
          </div>
        ) : null}
        {projects.error ? (
          <div className="box-row">
            <ErrorNote error={projects.error} />
          </div>
        ) : null}
        {projects.data ? (
          <>
            <label className="choice">
              <input
                type="radio"
                name="board"
                checked={projectNumber === null}
                onChange={() => setProjectNumber(null)}
              />
              <span>No board</span>
            </label>
            {projects.data.projects.map((board) => (
              <label key={board.number} className="choice">
                <input
                  type="radio"
                  name="board"
                  checked={projectNumber === board.number}
                  onChange={() => setProjectNumber(board.number)}
                />
                <span>{board.title}</span>
                <span className="muted mono small">#{board.number}</span>
              </label>
            ))}
            {projects.data.unavailableReason ? (
              <p className="muted box-row">
                {NO_BOARD[projects.data.unavailableReason] ?? projects.data.unavailableReason}
              </p>
            ) : null}
          </>
        ) : null}
      </Step>

      <Step no={4} title="Name" locked={installationId === null || repoIds.length === 0}>
        <div className="box-body">
          <label className="label" htmlFor="workspace-name">
            Workspace name
          </label>
          <input
            id="workspace-name"
            className="input"
            style={{ width: 340 }}
            maxLength={200}
            value={name}
            onChange={(event) => setName(event.target.value)}
          />
          <ErrorNote error={create.error} />
        </div>
        <div className="box-footer">
          <Button disabled={!ready || create.isPending} onClick={submit}>
            {create.isPending ? 'Creating…' : 'Create workspace'}
          </Button>
          {chosen ? (
            <span className="muted small">
              {repoIds.length} repositor{repoIds.length === 1 ? 'y' : 'ies'} of {chosen.accountLogin}
            </span>
          ) : null}
        </div>
      </Step>
    </div>
  )
}
