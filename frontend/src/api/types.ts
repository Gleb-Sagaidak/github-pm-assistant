// The shapes of the backend's answers, written by hand: there are few endpoints.
// Text that came from GitHub or from a model is marked `untrusted` in the comments and is only ever shown as text.

export type Uuid = string

export interface Me {
  login: string
  name: string | null
  avatarUrl: string | null
  workspaces: { id: Uuid; name: string }[]
}

export interface RepositoryOfWorkspace {
  /** Numeric GitHub id: runs and suggestions use it. */
  id: number
  /** Our id: the label endpoints use it. */
  repositoryId: Uuid
  owner: string
  name: string
  labelsConfirmed: boolean
}

export interface Workspace {
  id: Uuid
  name: string
  installationId: number
  accountLogin: string
  installationUsable: boolean
  projectNumber: number | null
  repositories: RepositoryOfWorkspace[]
  createdAt: string
}

export interface InstallationChoice {
  id: number
  accountLogin: string
  accountType: string
  suspended: boolean
}

export type Unavailable = 'ALREADY_IN_A_WORKSPACE' | 'NEEDS_MAINTAIN_ROLE'

export interface RepositoryChoice {
  id: number
  owner: string
  name: string
  isPrivate: boolean
  unavailable: Unavailable | null
  selectable: boolean
}

export interface ProjectChoices {
  projects: { nodeId: string; number: number; title: string }[]
  unavailableReason: string | null
}

export interface CreateWorkspaceBody {
  name: string
  installationId: number
  repoIds: number[]
  projectNumber?: number | null
}

// ---- Label roles

export type LabelRole = 'CATEGORY' | 'PRIORITY' | 'TOPIC' | 'IGNORE'
export type RoleSource = 'LLM' | 'USER' | 'DEV_SEED'

export interface LabelView {
  id: Uuid
  githubLabelId: number
  name: string
  color: string | null
  description: string | null
  role: LabelRole | null
  roleSource: RoleSource | null
  definition: string | null
  priorityRank: number | null
  removed: boolean
}

export interface RepositoryLabels {
  repositoryId: Uuid
  repository: string
  confirmed: boolean
  labelsSyncedAt: string | null
  labels: LabelView[]
}

export interface RoleAssignment {
  labelId: Uuid
  role: LabelRole
  definition?: string | null
  priorityRank?: number | null
}

export interface SyncResult {
  added: number
  updated: number
  removed: number
}

export interface SuggestedRoles {
  labels: RepositoryLabels
  runId: Uuid
  applied: number
  skipped: number
}

// ---- Suggestions

export type SuggestionStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'APPLIED' | 'FAILED'
export const SUGGESTION_STATUSES: SuggestionStatus[] = ['PENDING', 'APPROVED', 'REJECTED', 'APPLIED', 'FAILED']

export interface SuggestionSummary {
  id: Uuid
  status: SuggestionStatus
  repoId: number
  issueNumber: number
  /** untrusted: the title of the issue */
  title: string | null
  agent: string
  createdAt: string
  decidedAt: string | null
  /** untrusted: the values are label names and logins */
  actions: { type: ActionType; value: string | null }[]
}

export interface SuggestionPage {
  page: number
  hasMore: boolean
  suggestions: SuggestionSummary[]
}

export type ActionType = 'ADD_LABEL' | 'REMOVE_LABEL' | 'SET_ASSIGNEE'
export type ActionResultStatus = 'APPLIED' | 'SKIPPED' | 'FAILED' | 'REVERTED'

export interface ActionResult {
  status: ActionResultStatus
  detail: string | null
  githubRequestId: string | null
  executedAt: string
}

export interface SuggestedAction {
  id: Uuid
  seq: number
  type: ActionType
  params: { value?: string } & Record<string, unknown>
  /** untrusted: written by a model */
  justification: string
  result: ActionResult | null
}

/** The issue as an agent saw it. All text is untrusted. */
export interface IssueSnapshot {
  title: string
  body: string
  state: 'open' | 'closed'
  labels: string[]
  assignees: string[]
}

export interface Decision {
  outcome: 'APPROVED' | 'REJECTED'
  decidedBy: string
  decidedAt: string
  comment: string | null
}

export interface SuggestionDetail {
  id: Uuid
  status: SuggestionStatus
  repoId: number
  issueNumber: number
  runId: Uuid
  agent: string
  createdAt: string
  decidedAt: string | null
  appliedAt: string | null
  snapshot: IssueSnapshot
  /** untrusted: the whole answer of the agent, written by a model */
  justification: unknown
  actions: SuggestedAction[]
  decision: Decision | null
  /** null if GitHub could not be asked */
  currentIssue: { issue: IssueSnapshot; changedSince: boolean } | null
}

// ---- Runs

export type RunStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED'

export interface RunSummary {
  id: Uuid
  agent: string
  status: RunStatus
  repoId: number | null
  issueNumber: number | null
  startedAt: string
  finishedAt: string | null
  inputTokens: number
  outputTokens: number
  failureReason: string | null
}

export interface RunStep {
  seq: number
  type: 'LLM' | 'TOOL'
  tool: string | null
  arguments: unknown
  output: unknown
  error: boolean
  inputTokens: number | null
  outputTokens: number | null
  durationMs: number
}

export interface Run {
  id: Uuid
  agent: string
  status: RunStatus
  repoId: number | null
  issueNumber: number | null
  model: string | null
  startedAt: string
  finishedAt: string | null
  modelCalls: number
  inputTokens: number
  outputTokens: number
  cacheReadTokens: number
  repeatedCalls: number
  result: unknown
  failure: { reason: string; detail: string | null } | null
  suggestionId: Uuid | null
  steps: RunStep[]
}

export interface RunAccepted {
  runId: Uuid
  alreadyRunning: boolean
}

// ---- Audit

export interface AuditEvent {
  id: number
  occurredAt: string
  type: string
  actor: string | null
  runId: Uuid | null
  suggestionId: Uuid | null
  issueNumber: number | null
  payload: Record<string, unknown>
}

export interface AuditPage {
  page: number
  hasMore: boolean
  events: AuditEvent[]
}

export interface AuditFilter {
  type?: string
  issue?: string
  suggestionId?: string
  runId?: string
  from?: string
  to?: string
  page?: number
}

/** The audit event types, the same as `AuditEventType` in the backend. */
export const AUDIT_EVENT_TYPES = [
  'WORKSPACE_CREATED',
  'LABELS_CONFIRMED',
  'RUN_REJECTED',
  'LABEL_ROLES_SUGGESTED',
  'RUN_STARTED',
  'RUN_COMPLETED',
  'RUN_FAILED',
  'TOOL_CALLED',
  'OUTPUT_INVALID',
  'EXTERNAL_API_ERROR',
  'SUGGESTION_CREATED',
  'NO_ACTIONS_NEEDED',
  'DECISION_APPROVED',
  'DECISION_REJECTED',
  'DECISION_DENIED',
  'ACTION_APPLIED',
  'ACTION_SKIPPED',
  'ACTION_FAILED',
  'ACTION_REVERTED',
  'SUGGESTION_STALE',
  'SUGGESTION_APPLIED',
  'SUGGESTION_FAILED',
] as const
