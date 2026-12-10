let token = "",
  refreshInFlight;
const jsonHeaders = { "Content-Type": "application/json" };
async function read(response) {
  const body = await response.text();
  const result = body ? JSON.parse(body) : null;
  if (!response.ok) {
    const error = new Error(result?.message || "HTTP " + response.status);
    error.code = result?.code;
    throw error;
  }
  return result;
}
async function refresh() {
  const run = async () => {
    const r = await read(
      await fetch("/api/auth/token/refresh", { method: "POST" }),
    );
    token = r.data.accessToken;
  };
  if (!refreshInFlight)
    refreshInFlight = (
      navigator.locks
        ? navigator.locks.request("harbordesk:refresh", run)
        : run()
    ).finally(() => {
      refreshInFlight = null;
    });
  return refreshInFlight;
}
export async function publicAuth(path, data) {
  return read(
    await fetch("/api/auth/" + path, {
      method: "POST",
      headers: jsonHeaders,
      body: JSON.stringify(data),
    }),
  );
}
export async function login(identifier, password) {
  const r = await read(
    await fetch("/api/auth/login", {
      method: "POST",
      headers: jsonHeaders,
      body: JSON.stringify({ identifier, password }),
    }),
  );
  token = r.data.accessToken;
}
export async function api(path, method = "GET", data) {
  const send = () =>
    fetch("/api/" + path, {
      method,
      headers: { ...jsonHeaders, Authorization: "Bearer " + token },
      body: data === undefined ? undefined : JSON.stringify(data),
    });
  if (!token) await refresh();
  let r = await send();
  if (r.status === 401) {
    await refresh();
    r = await send();
  }
  return read(r);
}
export async function logout() {
  await api("auth/logout", "POST");
  token = "";
}
