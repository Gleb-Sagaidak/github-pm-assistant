// The progress agent (stage 5) has no API yet. These are the places the UI will call once it has: a button on the
// Runs page, and the progress view of a suggestion. Until then the button stays off and nothing is sent.

export const progressAgentAvailable = false

export class ProgressAgentUnavailable extends Error {
  constructor() {
    super('The progress agent is not available yet')
    this.name = 'ProgressAgentUnavailable'
  }
}

/** Will start a progress check of the current iteration of the workspace's board. */
export async function startProgressCheck(_workspaceId: string): Promise<never> {
  throw new ProgressAgentUnavailable()
}
