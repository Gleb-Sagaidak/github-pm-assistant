import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, ApiError, withQuery } from './client'
import type {
  AuditFilter,
  AuditPage,
  CreateWorkspaceBody,
  InstallationChoice,
  Me,
  ProjectChoices,
  SuggestionDetail,
  SuggestionPage,
  SuggestionStatus,
  RepositoryChoice,
  RepositoryLabels,
  Run,
  RunAccepted,
  RunSummary,
  RoleAssignment,
  SuggestedRoles,
  SyncResult,
  Workspace,
} from './types'

const workspacePath = (wid: string) => `/api/workspaces/${wid}`

// ---- Who is signed in

/** `null` when nobody is signed in: that is an answer here, not an error. */
export function useMe() {
  return useQuery({
    queryKey: ['me'],
    queryFn: async (): Promise<Me | null> => {
      try {
        return await api.get<Me>('/api/me')
      } catch (error) {
        if (error instanceof ApiError && error.status === 401) return null
        throw error
      }
    },
    staleTime: 60_000,
    retry: false,
  })
}

// ---- Workspaces and onboarding

export function useWorkspaces() {
  return useQuery({ queryKey: ['workspaces'], queryFn: () => api.get<Workspace[]>('/api/workspaces') })
}

export function useWorkspace(wid: string) {
  return useQuery({ queryKey: ['workspace', wid], queryFn: () => api.get<Workspace>(workspacePath(wid)), retry: false })
}

export function useInstallUrl() {
  return useQuery({
    queryKey: ['install-url'],
    queryFn: () => api.get<{ url: string }>('/api/github/install-url'),
    staleTime: Infinity,
  })
}

export function useInstallations() {
  return useQuery({
    queryKey: ['installations'],
    queryFn: () => api.get<InstallationChoice[]>('/api/github/installations'),
    // The user may have just installed the App on GitHub and come back.
    refetchOnWindowFocus: true,
  })
}

export function useRepositoryChoices(installationId: number | null) {
  return useQuery({
    queryKey: ['installation-repositories', installationId],
    queryFn: () => api.get<RepositoryChoice[]>(`/api/github/installations/${installationId}/repositories`),
    enabled: installationId !== null,
  })
}

export function useProjectChoices(installationId: number | null) {
  return useQuery({
    queryKey: ['installation-projects', installationId],
    queryFn: () => api.get<ProjectChoices>(`/api/github/installations/${installationId}/projects`),
    enabled: installationId !== null,
  })
}

export function useCreateWorkspace() {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (body: CreateWorkspaceBody) => api.post<Workspace>('/api/workspaces', body),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['me'] })
      void client.invalidateQueries({ queryKey: ['workspaces'] })
    },
  })
}

// ---- Label roles

const labelsPath = (wid: string, rid: string) => `${workspacePath(wid)}/repositories/${rid}/labels`

export function useLabels(wid: string, rid: string) {
  return useQuery({ queryKey: ['labels', wid, rid], queryFn: () => api.get<RepositoryLabels>(labelsPath(wid, rid)) })
}

/** The mutations of the roles all answer with the labels as they are now, which replace the cached ones. */
function useLabelsMutation<TVars, TResult>(
  wid: string,
  rid: string,
  call: (vars: TVars) => Promise<TResult>,
  labelsOf: (result: TResult) => RepositoryLabels,
) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: call,
    onSuccess: (result) => {
      client.setQueryData(['labels', wid, rid], labelsOf(result))
      // The confirmation mark of the repository is shown in the workspace as well.
      void client.invalidateQueries({ queryKey: ['workspace', wid] })
      void client.invalidateQueries({ queryKey: ['workspaces'] })
    },
  })
}

export function useAssignRoles(wid: string, rid: string) {
  return useLabelsMutation(
    wid,
    rid,
    (roles: RoleAssignment[]) => api.put<RepositoryLabels>(labelsPath(wid, rid), roles),
    (labels) => labels,
  )
}

export function useConfirmRoles(wid: string, rid: string) {
  return useLabelsMutation(
    wid,
    rid,
    () => api.post<RepositoryLabels>(`${labelsPath(wid, rid)}/confirm`),
    (labels) => labels,
  )
}

export function useSuggestRoles(wid: string, rid: string) {
  return useLabelsMutation(
    wid,
    rid,
    () => api.post<SuggestedRoles>(`${labelsPath(wid, rid)}/suggest-roles`),
    (suggested) => suggested.labels,
  )
}

export function useSyncLabels(wid: string, rid: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: () => api.post<SyncResult>(`${labelsPath(wid, rid)}/sync`),
    onSuccess: () => client.invalidateQueries({ queryKey: ['labels', wid, rid] }),
  })
}

// ---- Suggestions

export function useSuggestions(wid: string, status: SuggestionStatus | '', page: number) {
  return useQuery({
    queryKey: ['suggestions', wid, status, page],
    queryFn: () => api.get<SuggestionPage>(withQuery(`${workspacePath(wid)}/suggestions`, { status, page })),
    refetchInterval: 15_000,
  })
}

export function useSuggestion(wid: string, id: string) {
  return useQuery({
    queryKey: ['suggestion', wid, id],
    queryFn: () => api.get<SuggestionDetail>(`${workspacePath(wid)}/suggestions/${id}`),
    retry: false,
    // After an approval the changes are made in the background: follow it until it ends.
    refetchInterval: (query) => (query.state.data?.status === 'APPROVED' ? 1500 : false),
  })
}

export function useDecide(wid: string, id: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: ({ outcome, comment }: { outcome: 'approve' | 'reject'; comment: string }) =>
      api.post<{ id: string; status: SuggestionStatus }>(`${workspacePath(wid)}/suggestions/${id}/${outcome}`, {
        comment: comment.trim() || null,
      }),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: ['suggestion', wid, id] })
      void client.invalidateQueries({ queryKey: ['suggestions', wid] })
    },
  })
}

// ---- Runs

const ACTIVE = new Set(['QUEUED', 'RUNNING'])

export function useRuns(wid: string) {
  return useQuery({
    queryKey: ['runs', wid],
    queryFn: () => api.get<RunSummary[]>(`${workspacePath(wid)}/runs`),
    refetchInterval: (query) => (query.state.data?.some((run) => ACTIVE.has(run.status)) ? 2500 : 15_000),
  })
}

export function useRun(wid: string, id: string | null, follow = false) {
  return useQuery({
    queryKey: ['run', wid, id],
    queryFn: () => api.get<Run>(`${workspacePath(wid)}/runs/${id}`),
    enabled: id !== null,
    refetchInterval: (query) => (follow && query.state.data && ACTIVE.has(query.state.data.status) ? 2000 : false),
  })
}

export function useStartTriage(wid: string) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: (body: { repoId: number; issueNumber: number }) =>
      api.post<RunAccepted>(`${workspacePath(wid)}/runs/triage`, body),
    onSuccess: () => client.invalidateQueries({ queryKey: ['runs', wid] }),
  })
}

// ---- Audit

export function useAudit(wid: string, filter: AuditFilter) {
  return useQuery({
    queryKey: ['audit', wid, filter],
    queryFn: () =>
      api.get<AuditPage>(
        withQuery(`${workspacePath(wid)}/audit`, {
          type: filter.type,
          issue: filter.issue,
          suggestionId: filter.suggestionId,
          runId: filter.runId,
          // The inputs are dates; the backend wants moments. A day is [00:00, next 00:00) in the viewer's zone.
          from: filter.from ? new Date(`${filter.from}T00:00:00`).toISOString() : undefined,
          to: filter.to ? new Date(new Date(`${filter.to}T00:00:00`).getTime() + 86_400_000).toISOString() : undefined,
          page: filter.page,
        }),
      ),
    placeholderData: (previous) => previous,
  })
}
