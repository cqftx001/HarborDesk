import React, { useState } from "react";
import { login, publicAuth } from "./session";

export default function AuthPage({ done, error, act, busy, clear }) {
  const [mode, setMode] = useState("login");
  const [info, setInfo] = useState("");
  const [username, setUsername] = useState("");
  const [email, setEmail] = useState("");
  const registering = mode === "register";
  function switchMode(next) {
    setMode(next);
    setInfo("");
    clear();
  }
  async function submit(e) {
    e.preventDefault();
    const password = new FormData(e.currentTarget).get("password");
    await act(async () => {
      setInfo("");
      if (registering) {
        const r = await publicAuth("register", { username, email, password });
        setMode("login");
        setInfo(`员工账号已创建（${r.data.email}），请登录。`);
        return;
      }
      await login(username, password);
      await done();
    });
  }
  return (
    <section className="signin">
      <div className="auth-brand">HarborDesk</div>
      <h1>{registering ? "注册员工账号" : "登录货柜工作台"}</h1>
      <form key={mode} onSubmit={submit}>
        <label>
          账号
          <input
            name="name"
            autoComplete="username"
            required
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            minLength={registering ? 3 : 1}
            maxLength={registering ? 32 : 254}
            pattern={registering ? "[A-Za-z0-9._\\-]+" : undefined}
            title="3–32 位字母、数字、点、下划线或连字符"
          />
        </label>
        {registering && (
          <label>
            工作邮箱
            <input
              type="email"
              name="email"
              autoComplete="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
            />
          </label>
        )}
        <div className="password-field">
          <label>
            密码
            <input
              type="password"
              name="password"
              required
              autoComplete={registering ? "new-password" : "current-password"}
              minLength={registering ? 8 : 1}
              aria-describedby={registering ? "password-rules" : undefined}
              maxLength={72}
            />
          </label>
          {registering && (
            <details className="password-rules">
              <summary id="password-rules">
                8–72 位，含大小写字母、数字和符号
              </summary>
              <span>
                可用符号 <code>!@#$%^&amp;*._-</code>
              </span>
            </details>
          )}
        </div>
        <button disabled={busy}>{registering ? "创建员工账号" : "登录"}</button>
      </form>
      <div className="auth-links">
        {registering ? (
          <button onClick={() => switchMode("login")}>返回登录</button>
        ) : (
          <button onClick={() => switchMode("register")}>员工自助注册</button>
        )}
      </div>
      {info && <p role="status">{info}</p>}
      {error && <p role="alert">{error}</p>}
    </section>
  );
}
