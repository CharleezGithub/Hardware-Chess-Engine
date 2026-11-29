# Ai has been used to add plot atrributes, labels, and legends to the plots
# The generated images are used in the README.md file of the project repository
import numpy as np
import matplotlib.pyplot as plt

# Benchmark data (32 MHz target clock, Basys 3 XC7A35T)
depths = np.array([1, 2, 3, 4, 5, 6, 7, 8, 9])

luts = np.array([10796, 11285, 11052, 11014, 10859, 11210, 11719, 11046, 12038])
luts_pct = np.array([51.90, 54.25, 53.13, 52.95, 52.21, 53.89, 56.34, 53.11, 57.88])

ffs = np.array([1446, 1595, 1749, 1906, 2070, 2229, 2382, 2537, 2687])
ffs_pct = np.array([3.48, 3.83, 4.20, 4.58, 4.98, 5.36, 5.73, 6.10, 6.46])

fmax = np.array([34.00, 33.04, 33.13, 32.77, 33.14, 33.80, 33.69, 33.09, 33.39])

time_min = np.array([0.004, 0.006, 0.005, 0.020, 0.061, 0.568, 5.025, 62.748, 408.026])
time_max = np.array([0.016, 0.016, 0.021, 0.041, 1.318, 8.071, 55.117, 737.251, 5945.780])

def save_plot(fig, filename):
    fig.tight_layout()
    fig.savefig("pictures/" + filename, dpi=300, bbox_inches="tight")
    plt.close(fig)

# 1. Response Time (Log Scale)
fig, ax = plt.subplots(figsize=(6.5, 4.2))
ax.fill_between(depths, time_min, time_max, color="#2563eb", alpha=0.18, label="Min–Max Range")
ax.plot(depths, time_max, marker="o", color="#2563eb", linewidth=2, label="Max Time (Mid-Game)")
ax.plot(depths, time_min, marker="s", linestyle="--", color="#60a5fa", linewidth=1.5, label="Min Time (Opening)")
ax.axhline(15, color="#dc2626", linestyle=":", linewidth=1.8, label="15 s/move Budget (10-min game)")
ax.axvline(6, color="#16a34a", linestyle="--", alpha=0.7, label="Optimal Depth (6)")
ax.set_yscale("log")
ax.set_title("Move Response Time vs. Search Depth (Log Scale)", fontweight="bold")
ax.set_xlabel("Search Depth (Ply)")
ax.set_ylabel("Response Time (s)")
ax.set_xticks(depths)
ax.grid(True, which="both", linestyle="--", alpha=0.4)
ax.legend(fontsize=8.5, loc="upper left")
save_plot(fig, "1_response_time_log.png")

# 2. Response Time (Linear Scale)
fig, ax = plt.subplots(figsize=(6.5, 4.2))
ax.fill_between(depths, time_min, time_max, color="#2563eb", alpha=0.18, label="Min–Max Range")
ax.plot(depths, time_max, marker="o", color="#2563eb", linewidth=2, label="Max Time (Mid-Game)")
ax.plot(depths, time_min, marker="s", linestyle="--", color="#60a5fa", linewidth=1.5, label="Min Time (Opening)")
ax.axhline(15, color="#dc2626", linestyle=":", linewidth=1.8, label="15 s/move Budget (10-min game)")
ax.axvline(6, color="#16a34a", linestyle="--", alpha=0.7, label="Optimal Depth (6)")
ax.set_title("Move Response Time vs. Search Depth (Linear Scale)", fontweight="bold")
ax.set_xlabel("Search Depth (Ply)")
ax.set_ylabel("Response Time (s)")
ax.set_xticks(depths)
ax.set_ylim(0, 6200)
ax.grid(True, linestyle="--", alpha=0.4)
ax.legend(fontsize=8.5, loc="upper left")
save_plot(fig, "2_response_time_linear.png")

# 3. FPGA Resource Utilization (%)
fig, ax = plt.subplots(figsize=(6.5, 4.2))
ax.plot(depths, luts_pct, marker="o", color="#7c3aed", linewidth=2, label="LUTs (% of 20,800)")
ax.plot(depths, ffs_pct, marker="s", color="#059669", linewidth=2, label="Flip-Flops (% of 41,600)")
ax.set_title("FPGA Resource Utilization vs. Search Depth", fontweight="bold")
ax.set_xlabel("Search Depth (Ply)")
ax.set_ylabel("Utilization (%)")
ax.set_xticks(depths)
ax.set_ylim(0, 70)
ax.grid(True, linestyle="--", alpha=0.4)
ax.legend(fontsize=9, loc="center right")
save_plot(fig, "3_fpga_utilization_pct.png")

# 4. Raw LUT Count
fig, ax = plt.subplots(figsize=(6.5, 4.2))
ax.plot(depths, luts, marker="o", color="#f97316", linewidth=2, label="Used LUTs")
ax.set_title("LUT Count vs. Search Depth", fontweight="bold")
ax.set_xlabel("Search Depth (Ply)")
ax.set_ylabel("LUT Count (out of 20,800)")
ax.set_xticks(depths)
ax.set_ylim(9500, 13000)
ax.grid(True, linestyle="--", alpha=0.4)
save_plot(fig, "4_lut_count.png")

# 5. Raw Flip-Flop Count with Linear Trend Line
m, b = np.polyfit(depths, ffs, 1)
ffs_fit = m * depths + b
r_squared = 1 - (np.sum((ffs - ffs_fit) ** 2) / np.sum((ffs - np.mean(ffs)) ** 2))

fig, ax = plt.subplots(figsize=(6.5, 4.2))
ax.plot(depths, ffs, marker="s", linestyle="None", markersize=7, color="#0ea5e9", label="Measured Flip-Flops")
ax.plot(
    depths,
    ffs_fit,
    linestyle="--",
    color="#0369a1",
    linewidth=2,
    label=f"Linear Fit: $y = {m:.2f}d + {b:.1f}$ ($R^2 = {r_squared:.4f}$)"
)
ax.set_title("Flip-Flop Count vs. Search Depth", fontweight="bold")
ax.set_xlabel("Search Depth (Ply)")
ax.set_ylabel("Flip-Flop Count (out of 41,600)")
ax.set_xticks(depths)
ax.set_ylim(1000, 3000)
ax.grid(True, linestyle="--", alpha=0.4)
ax.legend(fontsize=9, loc="upper left")
save_plot(fig, "5_ff_count.png")

# 6. Maximum Operating Frequency (Fmax)
fig, ax = plt.subplots(figsize=(6.5, 4.2))
ax.plot(depths, fmax, marker="o", color="#d97706", linewidth=2, label="Achieved $F_{max}$")
ax.axhline(32.0, color="#374151", linestyle="--", linewidth=1.5, label="Target Clock (32.0 MHz)")
ax.set_title("Maximum Operating Frequency ($F_{max}$)", fontweight="bold")
ax.set_xlabel("Search Depth (Ply)")
ax.set_ylabel("Frequency (MHz)")
ax.set_xticks(depths)
ax.set_ylim(30, 36)
ax.grid(True, linestyle="--", alpha=0.4)
ax.legend(fontsize=9, loc="upper right")
save_plot(fig, "6_fmax.png")

print("Saved all 6 individual plots.")