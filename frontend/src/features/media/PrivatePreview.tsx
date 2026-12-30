import { useEffect, useState } from "react";

export function PrivatePreview({
  path,
  label,
  pages = false,
}: {
  path: string;
  label: string;
  pages?: boolean;
}) {
  const [page, setPage] = useState(0);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    if (!page) return;
    const timer = setTimeout(() => setPage(0), 60000);
    return () => clearTimeout(timer);
  }, [page, path]);
  function show(index: number) {
    setFailed(false);
    setPage(index);
  }
  return (
    <div>
      <button type="button" onClick={() => show(page ? 0 : 1)}>
        {page ? "Close preview" : "Preview " + label}
      </button>
      {page > 0 && (
        <>
          {pages && (
            <div>
              <button
                type="button"
                disabled={page === 1}
                onClick={() => show(page - 1)}
              >
                Previous page
              </button>
              Page {page}
              <button
                type="button"
                disabled={page >= 25 || failed}
                onClick={() => show(page + 1)}
              >
                Next page
              </button>
            </div>
          )}
          {failed ? (
            <p role="status">
              Preview unavailable. The page may be missing or the safety check
              could not be completed.
            </p>
          ) : (
            <img
              key={path + page}
              className="max-h-96 max-w-full object-contain"
              referrerPolicy="no-referrer"
              alt={label}
              src={path + (pages ? "?page=" + page : "")}
              onError={() => setFailed(true)}
            />
          )}
        </>
      )}
    </div>
  );
}
