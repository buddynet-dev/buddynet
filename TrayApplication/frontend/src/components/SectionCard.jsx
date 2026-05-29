// Shared card wrapper used by all dashboard panels.

/**
 * @param {{ title: string, children: React.ReactNode }} props
 */
export default function SectionCard({ title, children }) {
  return (
    <div className="section-card">
      {title && <h2 className="section-card__title">{title}</h2>}
      <div className="section-card__body">{children}</div>
    </div>
  );
}
