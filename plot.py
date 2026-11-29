import matplotlib.pyplot as plt

fig, ax = plt.subplots(figsize=(5, 1.2), dpi=300)
ax.text(
    0.5, 0.5,
    r"$F_{\max} = \frac{1}{T_{\mathrm{clk}} - \mathrm{WNS}} =
      \frac{1000}{31.25 - \mathrm{WNS}}\ \mathrm{MHz}$",
    fontsize=16, ha="center", va="center"
)
ax.axis("off")
fig.savefig("pictures/" + "fmax_equation.png", dpi=300, transparent=True, bbox_inches="tight")