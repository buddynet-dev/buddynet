// Base API client. All fetch calls go through here.
// TODO: implement request logic, error handling, JSON detection

const BASE_URL = import.meta.env.VITE_API_BASE_URL ?? "http://localhost:5173";

export async function apiGet(path) {
  // TODO: implement
  console.log("GET", BASE_URL + path);
  return null;
}

export async function apiPost(path, body) {
  // TODO: implement
  console.log("POST", BASE_URL + path, body);
  return null;
}

export async function apiPut(path, body) {
  // TODO: implement
  console.log("PUT", BASE_URL + path, body);
  return null;
}

export default { apiGet, apiPost, apiPut, BASE_URL };
