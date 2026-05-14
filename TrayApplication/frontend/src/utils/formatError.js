// Converts backend/network errors to displayable messages.
// TODO: implement error normalization logic

/**
 * @param {unknown} error
 * @returns {string}
 */
export function formatError(error) {
  if (!error) return "";
  if (typeof error === "string") return error;
  if (error instanceof Error) return error.message;
  // TODO: handle backend error response shapes
  return "An unexpected error occurred.";
}
