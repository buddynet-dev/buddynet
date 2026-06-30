// Converts backend/network errors to displayable messages.

/**
 * @param {unknown} error
 * @returns {string}
 */
export function formatError(error) {
  if (!error) return "";
  if (typeof error === "string") return error;
  if (error instanceof Error) return error.message;
  return "An unexpected error occurred.";
}
