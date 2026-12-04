import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { LabelRoles } from '../components/LabelRoles'
import { useWorkspaceContext } from '../components/Layout'
import { Box, Note, PageHead, Section } from '../components/ui'
import { formatDateTime } from '../lib/format'

export function Settings() {
  const workspace = useWorkspaceContext()
  const [params] = useSearchParams()
  const [chosen, setChosen] = useState(workspace.repositories[0]?.repositoryId ?? '')
  const repository = workspace.repositories.find((repo) => repo.repositoryId === chosen)

  return (
    <>
      <PageHead
        eyebrow={workspace.name}
        title="Settings"
        lead={
          params.get('welcome')
            ? 'The workspace is created. One step is left: tell agents what your labels mean.'
            : 'The labels of each repository and what they mean to agents.'
        }
      />

      <Section title="Workspace">
        <Box flush>
          <table className="table info">
            <tbody>
              <tr>
                <td>GitHub account</td>
                <td className="mono">{workspace.accountLogin}</td>
              </tr>
              <tr>
                <td>Installation</td>
                <td>{workspace.installationUsable ? 'active' : 'removed or suspended on GitHub'}</td>
              </tr>
              <tr>
                <td>Board</td>
                <td>
                  {workspace.projectNumber === null ? 'none' : <span className="mono">#{workspace.projectNumber}</span>}
                </td>
              </tr>
              <tr>
                <td>Created</td>
                <td>{formatDateTime(workspace.createdAt)}</td>
              </tr>
            </tbody>
          </table>
        </Box>
      </Section>

      <Section title="Label roles">
        {workspace.repositories.length > 1 ? (
          <div className="segmented mb" role="group" aria-label="Repository">
            {workspace.repositories.map((repo) => (
              <button
                key={repo.repositoryId}
                aria-pressed={repo.repositoryId === chosen}
                onClick={() => setChosen(repo.repositoryId)}
              >
                {repo.name}
                {repo.labelsConfirmed ? '' : ' •'}
              </button>
            ))}
          </div>
        ) : null}
        {repository ? (
          <>
            {/* A new key for every repository, so the edits of one never end up in another. */}
            <LabelRoles key={repository.repositoryId} workspaceId={workspace.id} repository={repository} />
          </>
        ) : (
          <Note>This workspace has no repositories.</Note>
        )}
      </Section>

      <p className="muted small" style={{ marginTop: 44 }}>
        Adding or removing repositories and members is not part of this version.
      </p>
    </>
  )
}
