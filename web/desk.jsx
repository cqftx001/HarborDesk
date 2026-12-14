import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import { api, logout } from "./session";
import AuthPage from "./AuthPage";
import "./style.css";

const label = {
  FOUND: "已查到",
  NO_ETA: "缺少 ETA",
  NOT_FOUND: "未查到柜",
  UNAVAILABLE: "来源未接通",
  PENDING: "待确认",
  CONFIRMED: "已确认",
  SUPERSEDED: "已替代",
  OVERDUE: "超时跟进",
  REVIEW: "人工核对",
  QUEUED: "发送排队",
  SENT: "已发出",
  VERIFY: "核实发送结果",
  SENDING: "发送中",
  CANCELLED: "已取消",
  NOT_MENTIONED: "未提及，继续等待",
  ERROR: "需人工核对",
};
const status = (v) => label[v] || v;
const progressLabel = {
  UNAVAILABLE: "查询失败",
  NOT_FOUND: "未查到",
  NO_ETA: "暂无 ETA",
  READY: "待通知",
  SENDING: "待发送",
  WAITING: "待回复",
  OVERDUE: "超时未确认",
  CHECK: "待核实",
  CONFIRMED: "已确认",
  REPLAN: "需重新安排",
};
const aiVerdict = {
  CONFIRMED: "同意，但未点名柜号",
  PENDING: "待定，依据不足",
  RESCHEDULE: "要求改期",
  REVIEW: "不明确",
};
function Grid({ heads, children }) {
  return (
    <div className="scroll">
      <table>
        <thead>
          <tr>
            {heads.map((h, i) => (
              <th key={i}>{h}</th>
            ))}
          </tr>
        </thead>
        <tbody>{children}</tbody>
      </table>
    </div>
  );
}
const emptyFilter = { container: "", customer: "", from: "", to: "" };
function App() {
  const [me, setMe] = useState(null),
    [view, setView] = useState("货柜台账"),
    [msg, setMsg] = useState(""),
    [busy, setBusy] = useState(false);
  const [ships, setShips] = useState([]),
    [q, setQ] = useState(""),
    [tab, setTab] = useState("未完成"),
    [filter, setFilter] = useState(emptyFilter),
    [history, setHistory] = useState({ items: [], next: null }),
    [selected, select] = useState([]),
    [date, setDate] = useState("");
  const [preview, setPreview] = useState([]),
    [picks, setPicks] = useState([]),
    [batch, setBatch] = useState(""),
    [progress, setProgress] = useState([]);
  const [notices, setNotices] = useState([]),
    [tasks, setTasks] = useState([]),
    [reviews, setReviews] = useState([]),
    [report, setReport] = useState([]),
    [detail, setDetail] = useState(null),
    [summaryId, setSummaryId] = useState(null);
  const [notice, setNotice] = useState(""),
    [reply, setReply] = useState(""),
    [sender, setSender] = useState(""),
    [messageId, setMessageId] = useState(""),
    [checkNotes, setCheckNotes] = useState({});
  const loadMe = async () => setMe(await api("desk"));
  const action = async (fn) => {
    setBusy(true);
    setMsg("");
    try {
      await fn();
    } catch (e) {
      setMsg(e.message);
    } finally {
      setBusy(false);
    }
  };
  useEffect(() => {
    loadMe().catch(() => {});
  }, []);
  async function reload() {
    const [s, n, t, r] = await Promise.all([
      api("shipments"),
      api("notices"),
      api("tasks"),
      api("reviews"),
    ]);
    setShips(s);
    setNotices(n);
    setTasks(t);
    setReviews(r);
    if (batch) setProgress(await api("batches/" + encodeURIComponent(batch)));
    if (view === "货柜表格") setPreview(await api("sheet/preview"));
    if (me?.manager && view === "主管简报")
      setReport(await api("reports/today"));
  }
  useEffect(() => {
    if (!me) return;
    reload().catch((e) => setMsg(e.message));
    const timer = setInterval(() => reload().catch(() => {}), 4000);
    return () => clearInterval(timer);
  }, [me, batch, view]);
  const toggle = (xs, x) =>
    xs.includes(x) ? xs.filter((v) => v !== x) : [...xs, x];
  const open = async (id) =>
    setDetail(await api("shipments/" + encodeURIComponent(id)));
  async function searchHistory(cursor) {
    const params = new URLSearchParams(
      Object.entries(filter).filter(([, v]) => v.trim()),
    );
    if (cursor) params.set("cursor", cursor);
    const page = await api("shipments/history?" + params);
    setHistory((h) => ({
      items: cursor ? [...h.items, ...page.items] : page.items,
      next: page.next,
    }));
  }
  const word = q.trim().toLowerCase();
  const rows =
    tab === "历史查询"
      ? history.items
      : ships.filter((s) =>
          [s.container, s.customer, s.ownerName].some((v) =>
            v.toLowerCase().includes(word),
          ),
        );
  const nav = [
    "货柜台账",
    "货柜表格",
    "邮件与回信",
    "回信核对",
    "我的待办",
    ...(me?.manager ? ["主管简报"] : []),
  ];
  if (!me)
    return (
      <AuthPage
        done={loadMe}
        error={msg}
        act={action}
        busy={busy}
        clear={() => setMsg("")}
      />
    );
  return (
    <>
      <header>
        <b>HarborDesk</b>
        <span>港务运营</span>
        <aside>
          {me.user} · {me.manager ? "Manager" : "OP"}{" "}
          <span>{me.email || "未登记邮箱"}</span>{" "}
          <button
            onClick={() =>
              action(async () => {
                await logout();
                location.replace("/");
              })
            }
          >
            退出
          </button>
        </aside>
      </header>
      <main>
        <nav>
          {nav.map((v) => (
            <button
              className={v === view ? "active" : ""}
              key={v}
              onClick={() => {
                setView(v);
                setDetail(null);
                setMsg("");
              }}
            >
              {v}
            </button>
          ))}
        </nav>
        <section>
          <div className="title">
            <h1>{view}</h1>
            <small>
              {me.smtp ? "SMTP 发信" : "本地邮件箱"} ·{" "}
              {me.ai ? "模型识别" : "样例规则"}
            </small>
          </div>
          {msg && (
            <p className="feedback" role="status">
              {msg}
            </p>
          )}
          {view === "货柜台账" && (
            <>
              <div className="tools">
                {["未完成", "历史查询"].map((t) => (
                  <button
                    key={t}
                    className={t === tab ? "primary" : ""}
                    onClick={() => {
                      setTab(t);
                      select([]);
                      if (t === "历史查询") action(() => searchHistory());
                    }}
                  >
                    {t}
                    {t === "未完成" && `（${ships.length}）`}
                  </button>
                ))}
              </div>
              {tab === "历史查询" && (
                <form
                  className="tools"
                  onSubmit={(e) => {
                    e.preventDefault();
                    select([]);
                    action(() => searchHistory());
                  }}
                >
                  <input
                    aria-label="柜号"
                    placeholder="完整柜号"
                    value={filter.container}
                    onChange={(e) =>
                      setFilter({ ...filter, container: e.target.value })
                    }
                  />
                  <input
                    aria-label="客户"
                    placeholder="客户全名"
                    value={filter.customer}
                    onChange={(e) =>
                      setFilter({ ...filter, customer: e.target.value })
                    }
                  />
                  <label>
                    建单日期{" "}
                    <input
                      type="date"
                      aria-label="开始日期"
                      value={filter.from}
                      onChange={(e) =>
                        setFilter({ ...filter, from: e.target.value })
                      }
                    />
                  </label>
                  <label>
                    至{" "}
                    <input
                      type="date"
                      aria-label="结束日期"
                      value={filter.to}
                      onChange={(e) =>
                        setFilter({ ...filter, to: e.target.value })
                      }
                    />
                  </label>
                  <button className="primary" disabled={busy}>
                    查询
                  </button>
                </form>
              )}
              <div className="tools">
                {tab === "未完成" && (
                  <input
                    aria-label="搜索"
                    placeholder="搜索柜号、客户、负责人"
                    value={q}
                    onChange={(e) => {
                      setQ(e.target.value);
                      select([]);
                    }}
                  />
                )}
                <button
                  onClick={() =>
                    action(async () => {
                      await api("sheet/sync", "POST");
                      setMsg("ETA 和状态已写回表格");
                    })
                  }
                >
                  同步到 Sheet
                </button>
              </div>
              <div className="tools">
                <label>
                  拟定收货日{" "}
                  <input
                    type="date"
                    value={date}
                    onChange={(e) => setDate(e.target.value)}
                  />
                </label>
                <button
                  className="primary"
                  disabled={busy || !selected.length || !date}
                  onClick={() =>
                    action(async () => {
                      await api("notices", "POST", {
                        shipmentIds: selected,
                        receiptDate: date,
                      });
                      select([]);
                      setMsg("通知已排队，可在邮件页查看");
                      await reload();
                      if (tab === "历史查询") await searchHistory();
                    })
                  }
                >
                  生成通知（{selected.length}）
                </button>
              </div>
              <Grid
                heads={[
                  "",
                  "柜号 / 运输编号",
                  "客户",
                  "码头",
                  "ETA",
                  "状态",
                  "负责人",
                  "建单",
                ]}
              >
                {rows.map((s) => (
                  <tr key={s.id}>
                    <td>
                      <input
                        type="checkbox"
                        checked={selected.includes(s.id)}
                        onChange={() => select(toggle(selected, s.id))}
                      />
                    </td>
                    <td>
                      <button
                        className={
                          s.status === "OVERDUE" ? "link late" : "link"
                        }
                        onClick={() => action(() => open(s.id))}
                      >
                        {s.container}
                      </button>
                      {" "}
                      <button
                        className="link"
                        aria-label={`查看 ${s.container} 摘要`}
                        onClick={() => setSummaryId(s.id)}
                      >
                        摘要
                      </button>
                      <small>{s.id}</small>
                    </td>
                    <td>{s.customer}</td>
                    <td>{s.terminal}</td>
                    <td>
                      {s.lookupState === "FOUND"
                        ? s.eta
                        : status(s.lookupState)}
                    </td>
                    <td>
                      <em>
                        {progressLabel[s.status]}
                      </em>
                    </td>
                    <td>{s.ownerName}</td>
                    <td>{new Date(s.createdAt).toLocaleDateString("zh-CN")}</td>
                  </tr>
                ))}
              </Grid>
              {summaryId && (
                <ShipmentSummary id={summaryId} close={() => setSummaryId(null)} />
              )}
              {!rows.length && <p>暂无匹配记录。可从「货柜表格」建单。</p>}
              {tab === "未完成" && ships.length === 1000 && (
                <p>未完成货柜超过 1000 个，只显示最新的 1000 个。</p>
              )}
              {tab === "历史查询" && history.next && (
                <div className="tools">
                  <button
                    disabled={busy}
                    onClick={() => action(() => searchHistory(history.next))}
                  >
                    加载更多
                  </button>
                </div>
              )}
            </>
          )}
          {view === "货柜表格" && (
            <>
              <p>
                表格由 OP 维护。勾选后，AI 到码头网页查询 ETA 并填回表格；
                {me.ai ? "" : "当前未启用 AI，直接采用表格里已填的 ETA。"}
                状态由系统更新。
              </p>
              {preview.length > 0 && (
                <>
                  <Grid
                    heads={[
                      "选择",
                      "运输编号",
                      "柜号",
                      "客户",
                      "码头",
                      "ETA",
                      "状态",
                    ]}
                  >
                    {preview.map(({ row: r, status: state }) => (
                      <tr key={r.id}>
                        <td>
                          <input
                            type="checkbox"
                            checked={picks.includes(r.id)}
                            onChange={() => setPicks(toggle(picks, r.id))}
                          />
                        </td>
                        <td>{r.id}</td>
                        <td
                          className={
                            state === progressLabel.OVERDUE ? "late" : ""
                          }
                        >
                          {r.container}
                        </td>
                        <td>{r.customer}</td>
                        <td>{r.terminal}</td>
                        <td>{r.eta}</td>
                        <td>{state}</td>
                      </tr>
                    ))}
                  </Grid>
                  <button
                    onClick={() =>
                      setPicks(
                        preview.filter((l) => !l.row.eta).map((l) => l.row.id),
                      )
                    }
                  >
                    选中没有 ETA 的
                  </button>{" "}
                  <button
                    disabled={busy || !picks.length}
                    onClick={() =>
                      action(async () => {
                        const b = await api("batches", "POST", {
                          requestId: crypto.randomUUID(),
                          rows: preview
                            .map((l) => l.row)
                            .filter((r) => picks.includes(r.id)),
                        });
                        setBatch(b.id);
                        setPicks([]);
                        setMsg("已提交，结果将逐柜显示");
                      })
                    }
                  >
                    查询 ETA（{picks.length}）
                  </button>
                </>
              )}
              {batch && (
                <>
                  <h2>本批进度</h2>
                  <Grid heads={["运输编号", "处理结果"]}>
                    {progress.map((l) => (
                      <tr key={l.shipmentId}>
                        <td>{l.shipmentId}</td>
                        <td>
                          {l.result === "PENDING"
                            ? "等待查询"
                            : status(l.result)}{" "}
                          {l.detail}
                        </td>
                      </tr>
                    ))}
                  </Grid>
                </>
              )}
            </>
          )}
          {view === "邮件与回信" && (
            <>
              <Grid heads={["客户", "发送状态", "收件人", "原通知"]}>
                {notices.map((n) => (
                  <tr key={n.id}>
                    <td>{n.customer}</td>
                    <td>
                      {status(n.delivery)}
                      {n.sendError && ["QUEUED", "VERIFY"].includes(n.delivery) && (
                        <small>{n.sendError}</small>
                      )}
                      {n.checkedBy && (
                        <small>
                          {n.checkedBy} 核实：{n.checkNote}
                        </small>
                      )}
                    </td>
                    <td>{n.recipient}</td>
                    <td className="actions">
                      <button
                        onClick={() => {
                          setNotice(n.id);
                          setSender(n.recipient);
                          setMessageId("");
                          setReply("");
                        }}
                      >
                        查看 / 导入回信
                      </button>
                      {n.delivery === "VERIFY" && (
                        <input
                          aria-label="核实依据"
                          placeholder="核实依据，如：已发送文件夹里有这封"
                          value={checkNotes[n.id] || ""}
                          onChange={(e) =>
                            setCheckNotes({ ...checkNotes, [n.id]: e.target.value })
                          }
                        />
                      )}
                      {n.delivery === "VERIFY" &&
                        [true, false].map((ok) => (
                          <button
                            key={String(ok)}
                            disabled={busy || !checkNotes[n.id]?.trim()}
                            onClick={() =>
                              action(async () => {
                                await api(
                                  "notices/" + n.id + "/delivery-check",
                                  "POST",
                                  { accepted: ok, note: checkNotes[n.id] },
                                );
                                await reload();
                              })
                            }
                          >
                            {ok ? "已核实发出" : "已核实未发，重排"}
                          </button>
                        ))}
                    </td>
                  </tr>
                ))}
              </Grid>
              {notice && (
                <div className="panel">
                  <h2>原通知</h2>
                  <pre>{notices.find((n) => n.id === notice)?.body}</pre>
                  <label>
                    发件人
                    <input
                      value={sender}
                      onChange={(e) => setSender(e.target.value)}
                    />
                  </label>
                  <label>
                    邮件 Message-ID
                    <input
                      value={messageId}
                      onChange={(e) => setMessageId(e.target.value)}
                    />
                  </label>
                  <label>
                    客户回信
                    <textarea
                      rows="4"
                      value={reply}
                      onChange={(e) => setReply(e.target.value)}
                    />
                  </label>
                  <button
                    disabled={busy || !messageId || !reply}
                    onClick={() =>
                      action(async () => {
                        const r = await api(
                          "notices/" + notice + "/replies",
                          "POST",
                          { messageId, sender, text: reply },
                        );
                        setMsg(
                          "逐柜结果：" +
                            r.decisions
                              .map((x) => status(x.verdict))
                              .join("、"),
                        );
                        await reload();
                      })
                    }
                  >
                    识别并登记
                  </button>
                </div>
              )}
            </>
          )}
          {view === "回信核对" && (
            <>
              <p>
                模型读出的结论只是建议，改期和不明确的回信都要在这里由你确认后才生效。
              </p>
              <Grid
                heads={[
                  "柜号 / 客户",
                  "原定收货日",
                  "AI 结论",
                  "客户提议日期",
                  "原因 / 要求",
                  "依据原文",
                  "处理",
                ]}
              >
                {reviews.map((r) => (
                  <tr key={r.id}>
                    <td>
                      {r.container}
                      <small>{r.customer}</small>
                    </td>
                    <td>{r.receiptDate}</td>
                    <td>
                      <em>{aiVerdict[r.verdict] || "未识别"}</em>
                    </td>
                    <td>{r.proposedDate || "—"}</td>
                    <td>{r.reason || "—"}</td>
                    <td className="quote">
                      {r.quote ? <q>{r.quote}</q> : "—"}
                      <small>{r.messageId}</small>
                    </td>
                    <td className="actions">
                      {(r.proposedDate || r.verdict === "CONFIRMED") && (
                        <button
                          className="primary"
                          disabled={busy}
                          onClick={() =>
                            action(async () => {
                              const x = await api(
                                "reviews/" + r.id + "/accept",
                                "POST",
                              );
                              setMsg(r.container + "：" + x.result);
                              await reload();
                            })
                          }
                        >
                          {r.proposedDate
                            ? "按 " + r.proposedDate + " 重发通知"
                            : "采纳确认"}
                        </button>
                      )}
                      <button
                        disabled={busy}
                        onClick={() =>
                          action(async () => {
                            await api("reviews/" + r.id + "/dismiss", "POST");
                            await reload();
                          })
                        }
                      >
                        驳回
                      </button>
                      <button onClick={() => action(() => open(r.shipmentId))}>
                        详情
                      </button>
                    </td>
                  </tr>
                ))}
              </Grid>
              {!reviews.length && <p>没有需要核对的回信。</p>}
            </>
          )}
          {view === "我的待办" && (
            <>
              <Grid heads={["柜号", "类别", "说明", "处理"]}>
                {tasks.map((t) => (
                  <tr key={t.id}>
                    <td>{t.container}</td>
                    <td>{status(t.kind)}</td>
                    <td>{t.note}</td>
                    <td>
                      <button onClick={() => action(() => open(t.shipmentId))}>
                        核对
                      </button>
                    </td>
                  </tr>
                ))}
              </Grid>
              {!tasks.length && <p>当前没有待处理事项。</p>}
            </>
          )}
          {me.manager && view === "主管简报" && (
            <>
              <Grid heads={["负责人", "当前待确认", "其中已超时"]}>
                {report.map((r) => (
                  <tr key={r.ownerName}>
                    <td>{r.ownerName}</td>
                    <td>{r.pending}</td>
                    <td>{r.overdue}</td>
                  </tr>
                ))}
              </Grid>
              {!report.length && <p>当前没有已发出且待确认的事项。</p>}
            </>
          )}
          {detail && (
            <Detail
              key={detail.shipment.id}
              d={detail}
              close={() => setDetail(null)}
              act={action}
              after={async () => {
                await open(detail.shipment.id);
                await reload();
              }}
            />
          )}
        </section>
      </main>
    </>
  );
}
function ShipmentSummary({ id, close }) {
  const dialog = useRef(null);
  const [summary, setSummary] = useState(null);
  const [error, setError] = useState("");
  useEffect(() => {
    dialog.current.showModal();
    let active = true;
    api("shipments/" + encodeURIComponent(id) + "/summary")
      .then((s) => active && setSummary(s))
      .catch((e) => active && setError(e.message));
    return () => { active = false; };
  }, [id]);
  return (
    <dialog ref={dialog} className="summary" onClose={close} aria-labelledby="summary-title">
      <div className="title">
        <h2 id="summary-title">货柜摘要</h2>
        <button onClick={() => dialog.current.close()}>关闭</button>
      </div>
      {error ? <p role="alert">{error}</p> : !summary ? (
        <p role="status">正在查询…</p>
      ) : (
        <>
          <b>{summary.container}</b> · {summary.customer}
          <div><small>运输编号 {summary.shipmentId}</small></div>
          <dl>
            <dt>码头</dt><dd>{summary.terminal}</dd>
            <dt>ETA</dt><dd>{summary.eta || "暂无"}</dd>
            <dt>收货日</dt>
            <dd>
              {summary.confirmationState === "CONFIRMED"
                ? `${summary.receiptDate} · 客户已确认`
                : summary.confirmationState === "PENDING"
                  ? `${summary.receiptDate} · 拟定，待客户确认`
                  : "暂无有效安排"}
            </dd>
          </dl>
        </>
      )}
    </dialog>
  );
}

function Detail({ d, close, act, after }) {
  const s = d.shipment,
    [eta, setEta] = useState(s.eta || ""),
    [owner, setOwner] = useState(s.ownerName),
    [note, setNote] = useState("");
  const base = "shipments/" + encodeURIComponent(s.id);
  const panel = useRef(null);
  // The panel sits below a list that can be hundreds of rows long.
  useEffect(() => panel.current.scrollIntoView({ block: "start" }), [s.id]);
  return (
    <div className="panel" ref={panel}>
      <div className="title">
        <h2>{s.container} · 详情</h2>
        <button onClick={close}>关闭</button>
      </div>
      {s.changeNote && <p>{s.changeNote}</p>}
      <div className="tools">
        <label>
          更新 ETA{" "}
          <input
            type="date"
            value={eta}
            onChange={(e) => setEta(e.target.value)}
          />
        </label>
        <button
          onClick={() =>
            act(async () => {
              await api(base + "/eta", "PUT", { eta, revision: s.revision });
              await after();
            })
          }
        >
          保存 ETA
        </button>
      </div>
      <label>
        核对依据 / 交接说明
        <input value={note} onChange={(e) => setNote(e.target.value)} />
      </label>
      <div className="tools">
        <input
          aria-label="负责人"
          value={owner}
          onChange={(e) => setOwner(e.target.value)}
        />
        <button
          disabled={!note}
          onClick={() =>
            act(async () => {
              await api(base + "/handoff", "POST", { owner, note });
              await after();
            })
          }
        >
          交接给负责人
        </button>
      </div>
      {d.history.map((c) => (
        <p key={c.id}>
          {c.receiptDate} 收货 · {status(c.state)}　{c.evidence}{" "}
          {c.state === "PENDING" && (
            <button
              disabled={!note}
              onClick={() =>
                act(async () => {
                  await api("confirmations/" + c.id + "/confirm", "POST", {
                    note,
                  });
                  await after();
                })
              }
            >
              人工确认
            </button>
          )}
        </p>
      ))}
      {d.replies.map((r) => (
        <div key={r.messageId}>
          <small>客户回信 · {r.messageId}</small>
          <pre>{r.body}</pre>
        </div>
      ))}
      {d.handoffs.map((h) => (
        <p key={h.id}>
          {h.author} → {h.ownerName} · {h.note}
        </p>
      ))}
    </div>
  );
}
createRoot(document.getElementById("root")).render(<App />);
