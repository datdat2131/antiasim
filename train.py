"""Huấn luyện logistic regression. Chia theo NGƯỜI CHƠI để kiểm tra trên người chưa từng thấy.
Dùng: python train.py dataset.csv model.properties   (cần numpy)"""
import sys, numpy as np

def fit(x, y, l2=0.1, steps=3000, lr=0.1):
    w, b = np.zeros(x.shape[1]), 0.0
    cw = np.where(y == 1, 0.5 / y.mean(), 0.5 / (1 - y.mean()))
    for _ in range(steps):
        p = 1 / (1 + np.exp(-np.clip(x @ w + b, -30, 30)))
        e = (p - y) * cw
        w -= lr * (x.T @ e / len(y) + l2 * w / len(y))
        b -= lr * e.mean()
    return w, b

rows = [l.strip().split(",") for l in open(sys.argv[1]) if l.strip()]
who = np.array([r[0] for r in rows])
y = np.array([r[1] == "cheat" for r in rows], float)
x = np.array([r[3:] for r in rows], float)

rng = np.random.default_rng(1)
# một người có thể có cả 2 nhãn (tài khoản test): xếp theo nhãn chính
major = {u: int(y[who == u].mean() > 0.5) for u in set(who)}
split = {"train": [], "val": [], "test": []}
for label in (0, 1):
    ids = sorted(u for u in major if major[u] == label)
    if len(ids) < 5:
        sys.exit(f"Cần ít nhất 5 người cho nhãn {label}, hiện có {len(ids)}")
    rng.shuffle(ids)
    n = max(1, len(ids) // 5)
    split["test"] += ids[:n]
    split["val"] += ids[n:2 * n]
    split["train"] += ids[2 * n:]
m = {k: np.isin(who, v) for k, v in split.items()}

mean, scale = x[m["train"]].mean(0), x[m["train"]].std(0) + 1e-6
z = (x - mean) / scale
w, b = fit(z[m["train"]], y[m["train"]])
score = 1 / (1 + np.exp(-np.clip(z @ w + b, -30, 30)))

# ngưỡng chọn trên tập val: tối đa 0.5% false positive
neg = score[m["val"] & (y == 0)]
thr = max(float(np.quantile(neg, 0.995)) + 1e-6, 0.9)
ping = np.array([float(r[2]) for r in rows])

def report(name, mask):
    s, t = score[mask] >= thr, y[mask] == 1
    tp, fp = int((s & t).sum()), int((s & ~t).sum())
    fn, tn = int((~s & t).sum()), int((~s & ~t).sum())
    r = lambda a, b: a / b if b else float("nan")
    print(f"{name:14} n={mask.sum()} precision={r(tp, tp + fp):.3f} recall={r(tp, tp + fn):.3f} "
          f"F1={r(2 * tp, 2 * tp + fp + fn):.3f} FPR={r(fp, fp + tn):.4f} FNR={r(fn, fn + tp):.4f}")

for k in split:
    report(k, m[k])
for lo, hi in ((0, 80), (80, 180), (180, 10000)):
    mask = m["test"] & (ping >= lo) & (ping < hi)
    if mask.any():
        report(f"test ping {lo}+", mask)

join = lambda a: ",".join(f"{v:.10g}" for v in a)
open(sys.argv[2], "w").write(
    f"mean={join(mean)}\nscale={join(scale)}\nweight={join(w)}\nbias={b}\nthreshold={thr}\n")
