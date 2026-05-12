// Pure display component. Takes percentage (0–100) prop.

/**
 * @param {{ percentage: number }} props
 */
export default function ProgressBar({ percentage = 0 }) {
  const clamped = Math.min(100, Math.max(0, percentage));

  return (
    <div className="progress-bar" role="progressbar" aria-valuenow={clamped} aria-valuemin={0} aria-valuemax={100}>
      <div className="progress-bar__fill" style={{ width: `${clamped}%` }} />
      <span className="progress-bar__label">{clamped.toFixed(0)}%</span>
    </div>
  );
}
