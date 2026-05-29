// Base API client. All fetch calls go through here.

const BASE_URL = import.meta.env.VITE_API_BASE_URL ?? "http://localhost:8080";

/**
 * Handles the response from a fetch call, parsing JSON and throwing on error.
 * - 4xx: throws Error with body.message ?? response.statusText
 * - 5xx: throws Error("Server error. Please try again.")
 * - Network errors (TypeError) propagate naturally to callers.
 */
async function handleResponse(response) {
  if (response.ok) {
    return response.json();
  }

  if (response.status >= 400 && response.status < 500) {
    let body;
    try {
      body = await response.json();
    } catch {
      body = {};
    }
    throw new Error(body.message ?? response.statusText);
  }

  if (response.status >= 500) {
    throw new Error("Server error. Please try again.");
  }

  // Unexpected status — surface it
  throw new Error(response.statusText);
}

/**
 * Performs a GET request to BASE_URL + path.
 * Returns parsed JSON on success.
 * Throws Error on 4xx/5xx; TypeError propagates naturally on network failure.
 *
 * @param {string} path - The API path (e.g. "/jobs/123")
 * @returns {Promise<any>} Parsed JSON response body
 */
export async function apiGet(path) {
  const response = await fetch(BASE_URL + path);
  return handleResponse(response);
}

/**
 * Performs a POST request to BASE_URL + path.
 * - If body is FormData: sends as-is (browser sets multipart/form-data + boundary).
 * - If body is a plain object: JSON-stringifies and sets Content-Type: application/json.
 * Returns parsed JSON on success.
 * Throws Error on 4xx/5xx; TypeError propagates naturally on network failure.
 *
 * @param {string} path - The API path (e.g. "/jobs")
 * @param {FormData|object} body - Request body
 * @returns {Promise<any>} Parsed JSON response body
 */
export async function apiPost(path, body) {
  const isFormData = body instanceof FormData;

  const options = {
    method: "POST",
    body: isFormData ? body : JSON.stringify(body),
    ...(isFormData ? {} : { headers: { "Content-Type": "application/json" } }),
  };

  const response = await fetch(BASE_URL + path, options);
  return handleResponse(response);
}

export async function apiPut(path, body) {
  const isFormData = body instanceof FormData;

  const options = {
    method: "PUT",
    body: isFormData ? body : JSON.stringify(body),
    ...(isFormData ? {} : { headers: { "Content-Type": "application/json" } }),
  };

  const response = await fetch(BASE_URL + path, options);
  return handleResponse(response);
}

export default { apiGet, apiPost, apiPut, BASE_URL };
