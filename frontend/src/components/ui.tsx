import type { ButtonHTMLAttributes, ReactNode } from 'react'
import { ApiError } from '../api/client'

/**
 * Text that somebody else wrote: the issue, a comment, a model's reason. It is always rendered as a React text
 * node, never as HTML or Markdown, and line breaks are kept, so an HTML comment or a script tag shows up as the
 * characters it is made of.
 */
export function PlainText({ children, className = '' }: { children: string | null | undefined; className?: string }) {
  return (
    <span className={`plain ${className}`.trim()} dir="auto">
      {children ?? ''}
    </span>
  )
}

type Variant = 'solid' | 'ghost' | 'accent' | 'danger' | 'link'

export function Button({
  variant = 'solid',
  small = false,
  className = '',
  type = 'button',
  ...rest
}: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant; small?: boolean }) {
  const classes = ['btn', variant !== 'solid' && `btn--${variant}`, small && 'btn--small', className]
    .filter(Boolean)
    .join(' ')
  return <button type={type} className={classes} {...rest} />
}

/**
 * A grey-headed box that groups what belongs together. Without a `title` and `actions` there is no header;
 * `flush` leaves out the padding of the body, for a table or a list that runs edge to edge.
 */
export function Box({
  title,
  actions,
  flush = false,
  footer,
  className = '',
  children,
}: {
  title?: ReactNode
  actions?: ReactNode
  flush?: boolean
  footer?: ReactNode
  className?: string
  children?: ReactNode
}) {
  return (
    <div className={`box ${className}`.trim()}>
      {title || actions ? (
        <div className="box-header">
          <span>{title}</span>
          {actions ? <span className="row">{actions}</span> : null}
        </div>
      ) : null}
      {flush ? children : <div className="box-body">{children}</div>}
      {footer ? <div className="box-footer">{footer}</div> : null}
    </div>
  )
}

export function Status({ value }: { value: string }) {
  return <span className={`status status--${value}`}>{value.toLowerCase().replaceAll('_', ' ')}</span>
}

export function Note({ kind, children }: { kind?: 'warn' | 'error'; children: ReactNode }) {
  return (
    <div className={`note${kind ? ` note--${kind}` : ''}`} role={kind === 'error' ? 'alert' : undefined}>
      {children}
    </div>
  )
}

/** A failed request as a note: what the backend said, which is already written for people. */
export function ErrorNote({ error }: { error: unknown }) {
  if (!error) return null
  const message = error instanceof Error ? error.message : String(error)
  const status = error instanceof ApiError ? error.status : null
  return (
    <Note kind="error">
      {status ? <span className="mono">{status} </span> : null}
      <PlainText>{message}</PlainText>
    </Note>
  )
}

export function Loading({ what = 'Loading' }: { what?: string }) {
  return (
    <p className="muted spinner" role="status">
      {what}
    </p>
  )
}

export function PageHead({
  eyebrow,
  title,
  lead,
  actions,
}: {
  eyebrow?: string
  title: ReactNode
  lead?: ReactNode
  actions?: ReactNode
}) {
  return (
    <div className="head">
      <div>
        {eyebrow ? <div className="eyebrow">{eyebrow}</div> : null}
        <h1 className="title">{title}</h1>
        {lead ? <p className="lead">{lead}</p> : null}
      </div>
      {actions ? <div className="row">{actions}</div> : null}
    </div>
  )
}

export function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="section">
      <span className="eyebrow">{title}</span>
      {children}
    </section>
  )
}

export function Tags({ values, kind }: { values: string[]; kind?: 'add' | 'del' }) {
  if (values.length === 0) return <span className="muted">—</span>
  return (
    <span className="tags">
      {values.map((value) => (
        <span key={value} className={`tag${kind ? ` tag--${kind}` : ''}`}>
          <PlainText>{value}</PlainText>
        </span>
      ))}
    </span>
  )
}
