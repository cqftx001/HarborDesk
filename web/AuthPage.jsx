import React, { useState } from "react";
import { login, publicAuth } from "./session";

export default function AuthPage({ done, error, act, busy, clear }) {
  const [token] = useState(() =>
    new URLSearchParams(location.search).get("token"),
  );
  const [mode, setMode] = useState(token ? "verify" : "login");
  const [info, setInfo] = useState("");
  const [username, setUsername] = useState("");
  const [email, setEmail] = useState("");
  const [awaitingVerification, setAwaitingVerification] = useState(false);
  function switchMode(next) {
    setMode(next);
    setInfo("");
    clear();
  }
  async function submit(e) {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    await act(async () => {
      setInfo("");
      if (mode === "login") {
        try {
          await login(username, f.get("password"));
        } catch (error) {
          if (error.code === "AUTH_1008") {
            setAwaitingVerification(true);
            setInfo("请先验证注册邮箱，再登录工作台。");
            return;
          }
          throw error;
        }
        await done();
      } else if (mode === "register") {
        const r = await publicAuth("register", {
          username,
          email,
          password: f.get("password"),
        });
        setMode("login");
        setAwaitingVerification(r.data.emailVerificationRequired);
        setInfo(
          r.data.emailVerificationRequired
            ? `已登记 ${r.data.email}，请打开验证邮件后登录。`
            : `员工账号已创建。登记邮箱为 ${r.data.email}，本地演示未验证邮箱。`,
        );
      } else if (mode === "verify") {
        await publicAuth("email-verification/confirm", { token });
        history.replaceState(null, "", location.pathname);
        setMode("login");
        setAwaitingVerification(false);
        setInfo("邮箱已验证，可以登录。");
      } else {
        await publicAuth("email-verification/resend", { email });
        setMode("login");
        setInfo("如果账号正在等待验证，请检查收件箱。");
      }
    });
  }
  const titles = {
    login: "登录货柜工作台",
    register: "注册员工账号",
    verify: "验证员工邮箱",
    resend: "重发验证邮件",
  };
  return (
    <section className="signin">
      <div className="auth-brand">HarborDesk</div>
      <h1>{titles[mode]}</h1>
      <form key={mode} onSubmit={submit}>
        {(mode === "login" || mode === "register") && (
          <label>
            账号
            <input
              name="name"
              autoComplete="username"
              required
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              minLength={mode === "register" ? 3 : 1}
              maxLength={mode === "register" ? 32 : 254}
              pattern={mode === "register" ? "[A-Za-z0-9._\\-]+" : undefined}
              title="3–32 位字母、数字、点、下划线或连字符"
            />
          </label>
        )}
        {(mode === "register" || mode === "resend") && (
          <label>
            已有工作邮箱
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
        {(mode === "login" || mode === "register") && (
          <div className="password-field">
            <label>
              密码
              <input
                type="password"
                name="password"
                required
                autoComplete={
                  mode === "register" ? "new-password" : "current-password"
                }
                minLength={mode === "register" ? 8 : 1}
                aria-describedby={
                  mode === "register" ? "password-rules" : undefined
                }
                maxLength={72}
              />
            </label>
            {mode === "register" && (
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
        )}
        <button disabled={busy}>
          {mode === "login"
            ? "登录"
            : mode === "register"
              ? "创建员工账号"
              : mode === "verify"
                ? "确认验证"
                : "发送验证邮件"}
        </button>
      </form>
      <div className="auth-links">
        {mode === "login" ? (
          <>
            <button onClick={() => switchMode("register")}>员工自助注册</button>
            {awaitingVerification && <button onClick={() => switchMode("resend")}>重发验证邮件</button>}
          </>
        ) : (
          <button onClick={() => switchMode("login")}>返回登录</button>
        )}
      </div>
      {info && <p role="status">{info}</p>}
      {error && <p role="alert">{error}</p>}
    </section>
  );
}
