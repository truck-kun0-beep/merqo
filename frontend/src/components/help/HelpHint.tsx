import { Link } from 'react-router-dom'

/**
 * Concise non-blocking inline hint for complex fields with a "Learn more" link
 * into the Help center.
 */
export function HelpHint({
  text,
  topicId,
  className = 'text-xs text-slate-500',
}: {
  text: string
  topicId: string
  className?: string
}) {
  return (
    <span className={className}>
      {text}{' '}
      <Link to={`/about/${topicId}`} className="font-semibold text-merqo-700 hover:underline">
        Learn more
      </Link>
    </span>
  )
}
