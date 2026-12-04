const dateTime = new Intl.DateTimeFormat('en-GB', {
  day: '2-digit',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  const date = new Date(iso)
  return Number.isNaN(date.getTime()) ? '—' : dateTime.format(date)
}

export function formatDuration(from: string, to: string | null): string {
  if (!to) return '—'
  const seconds = Math.max(0, (new Date(to).getTime() - new Date(from).getTime()) / 1000)
  return seconds < 60 ? `${seconds.toFixed(1)} s` : `${Math.floor(seconds / 60)} min ${Math.round(seconds % 60)} s`
}

export function formatMillis(ms: number): string {
  return ms < 1000 ? `${ms} ms` : `${(ms / 1000).toFixed(1)} s`
}

export function formatTokens(count: number): string {
  return count >= 10_000
    ? `${(count / 1000).toFixed(0)}k`
    : count >= 1000
      ? `${(count / 1000).toFixed(1)}k`
      : String(count)
}

export function shortId(id: string): string {
  return id.slice(0, 8)
}

/** A link to an issue, built from the number and the repository of our own record, never from issue text. */
export function issueUrl(owner: string, repo: string, number: number): string {
  return `https://github.com/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/issues/${Number(number)}`
}

/** JSON as text for a `<pre>`; long values are cut so a page of steps stays light. */
export function prettyJson(value: unknown, limit = 4000): string {
  let text: string
  try {
    text = JSON.stringify(value, null, 2) ?? ''
  } catch {
    text = String(value)
  }
  return text.length > limit ? `${text.slice(0, limit)}\n… ${text.length - limit} more characters` : text
}
