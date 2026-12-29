// SPDX-License-Identifier: GPL-2.0-only
/*
 * NabuSuper v3.0 Built-in 4-State Adaptive Power & Game Engine
 * Target: Xiaomi Pad 5 (nabu / SM8150-AC) - HyperOS 3 (4.14.180) & AOSP (4.14.357)
 *
 * States:
 *  - SLEEP        (screen off): deep hibernation, CPU 4-7 asleep, E-cores <=1.11 GHz,
 *                               all bus floors 0, GPU nap ON, polling completely stopped.
 *  - NORMAL       (light use):  CPU 6-7 asleep, CPU 4-5 sleep when idle (cap 1.61 GHz),
 *                               E-cores 300-1785 MHz, all bus floors 0, GPU nap ON (150-499 MHz).
 *  - NORMAL_BOOST (real load):  auto-wakes CPU 4-7 & lifts ceilings to 2.42/2.96 GHz + 692 MHz GPU
 *                               only while real CPU >=65% or GPU >=55%, drops back after 2.4s calm.
 *  - VIDEO        (video_list): hardware Venus VPU 4K60 HDR, sleeps heavy cores CPU 4-7 (with
 *                               optional 1-core assist if E-cores saturate >=88%), bus floors 0,
 *                               GPU cap 345/257/499 MHz, AdrenoBoost 0.
 *  - GAME         (game_list):  strictly for checked apps (optional engine auto-detect OFF by default);
 *                               wakes CPU 4-7, pins TOP_TID->CPU7 (2.96 GHz), GFX_TID->CPU6 (2.42 GHz),
 *                               workers->CPU4-5, exiles background->CPU0-2, ZSTD background reclaim,
 *                               DDR/GPUBW 7980 + LLCC 9155 + L3 902/1075 + GPU 692 + AdrenoBoost 2
 *                               with board thermal guard (48 C).
 */

#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/init.h>
#include <linux/kobject.h>
#include <linux/sysfs.h>
#include <linux/workqueue.h>
#include <linux/sched.h>
#include <linux/sched/signal.h>
#include <linux/sched/task.h>
#include <linux/sched/mm.h>
#include <linux/kernel_stat.h>
#include <linux/math64.h>
#include <linux/cpumask.h>
#include <linux/cpuset.h>
#include <linux/cpufreq.h>
#include <linux/cgroup.h>
#include <linux/mm.h>
#include <linux/cred.h>
#include <linux/uidgid.h>
#include <linux/slab.h>
#include <linux/string.h>
#include <linux/mutex.h>
#include <linux/notifier.h>
#include <linux/msm_drm_notify.h>
#include <linux/thermal.h>
#include <linux/dcache.h>
#include <linux/delay.h>
#include <linux/input.h>
#include <linux/jiffies.h>

extern int nabu_devfreq_set_floor(const char *substr,
				  unsigned long min_f, unsigned long max_f);
extern int nabu_reclaim_task_anon(struct task_struct *task);
extern void nabu_kgsl_set_profile(unsigned int max_hz, bool no_nap,
				  unsigned int idle_ms);
extern int nabu_kgsl_get_load(void);
extern void nabu_set_adrenoboost(unsigned int level);

#ifdef CONFIG_SCHED_CORE_CTL
extern int core_ctl_set_boost(bool boost);
extern int nabu_core_ctl_set_limits(int first_cpu, unsigned int min_c,
				    unsigned int max_c);
#else
static inline int core_ctl_set_boost(bool boost) { return 0; }
static inline int nabu_core_ctl_set_limits(int first_cpu, unsigned int min_c,
					   unsigned int max_c) { return -ENODEV; }
#endif

#define NABU_MAX_CANDS		16
#define NABU_MAX_THREADS	128
#define NABU_MAX_BG_PROCS	128
#define NABU_LIST_LEN		2048

#define NABU_POLL_NORMAL_MS	800
#define NABU_POLL_VIDEO_MS	800
#define NABU_POLL_GAME_MS	1000

enum nabu_mode {
	NABU_MODE_SLEEP = 0,
	NABU_MODE_NORMAL,
	NABU_MODE_NORMAL_BOOST,
	NABU_MODE_VIDEO,
	NABU_MODE_GAME,
};

static const char * const nabu_mode_names[] = {
	"SLEEP",
	"NORMAL",
	"NORMAL_BOOST",
	"VIDEO",
	"GAME",
};

static DEFINE_MUTEX(nabu_lock);
static struct kobject *nabu_kobj;
static struct delayed_work nabu_poll_work;
static struct delayed_work nabu_boot_work;

/* Tunables exposed in /sys/kernel/nabu_super/ */
static bool gm_enabled = true;
static bool gm_auto_detect_engines; /* default FALSE: strictly checked game_list only */
static bool gm_core_isolation = true;
static bool gm_top_boost = true;
static bool gm_bg_reclaim = true;
static bool gm_adaptive_boost = true;
static bool gm_deep_sleep = true;
static bool gm_video_force;
static unsigned int gm_video_profile; /* 0 = Eco 4K, 1 = Balanced 4K, 2 = Max Eco */
static unsigned int gm_ddr_floor;     /* default 0 (Auto) outside games */
static unsigned int gm_game_adrenoboost = 2;
static unsigned int gm_mode_delay_sec = 15; /* 15s hold before eco/mode transitions */
static int gm_max_board_temp_mc = 48000;

static char gm_game_list[NABU_LIST_LEN] =
	"org.fouc.pcport,com.tinybuild.restory,com.tellusim.GravityMark";
static char gm_video_list[NABU_LIST_LEN] =
	"com.yandex.browser.alpha,com.yandex.browser,com.google.android.youtube,"
	"app.revanced.android.youtube,org.videolan.vlc,com.mxtech.videoplayer.ad,"
	"xyz.anilabx.app,ru.kinopoisk";

/* Live runtime state */
static bool screen_on = true;
static enum nabu_mode cur_mode = NABU_MODE_NORMAL;
static bool gm_boost_clamped;
static bool core_boost_held;
static bool video_assist_big;
static pid_t active_pid;
static char active_pkg[128] = "none";
static pid_t active_top_tid;
static pid_t active_gfx_tid;
static int last_reclaimed_procs;
static int last_board_temp_mc = 35000;
static int last_cpu_load;
static int last_gpu_load;
static enum nabu_mode pending_mode = NABU_MODE_NORMAL;
static unsigned long pending_since;
static bool pending_active;
static unsigned long boost_calm_since;
static bool boost_calm_active;
static unsigned long last_touch_jiffies;
static unsigned long screen_off_jiffies;
static int touch_wake_pending;
static int video_hot_ticks;
static int video_calm_ticks;
static int repin_ticks;
static int boot_enforce_pass;

#ifndef CONFIG_SCHED_CORE_CTL
/* Balanced refcount tracker for direct sched_isolate_cpu on !CORE_CTL kernels (AOSP) */
static unsigned int nabu_iso_mask;
#endif

/* CPU load delta tracker */
static u64 prev_busy_norm, prev_total_norm;
static u64 prev_busy_ecore, prev_total_ecore;

/* Thread runtime tracker for heaviest-thread pinning in GAME mode */
struct tid_rt_entry {
	pid_t tid;
	u64 last_rt;
};
static struct tid_rt_entry prev_rts[NABU_MAX_THREADS];
static int prev_rt_cnt;

static const char * const engine_libs[] = {
	"libunity.so",
	"libil2cpp.so",
	"libUE4.so",
	"libUE5.so",
	"libUnreal",
	"libgodot",
	"libSDL2",
	"libdxvk",
	"libGravityMark",
	"libbox64",
	"libfex",
	"libwinlator",
	"libcocos",
};

static const char * const ignored_pkgs[] = {
	"com.miui.home",
	"com.android.systemui",
	"com.android.settings",
	"com.android.launcher",
	"com.android.vending",
	"com.xiaomi.",
	"com.miui.",
	"com.hyperhelper.",
	"com.nabusuper.control",
	"com.yandex.browser",
	"mark.via",
	"com.android.chrome",
	"org.mozilla.",
	"com.google.android.gms",
};

static int nabu_read_board_temp_mc(void)
{
	static const char * const zones[] = {
		"quiet-therm-adc", "xo-therm-adc", "skin-msm-therm-adc", "battery"
	};
	struct thermal_zone_device *tz;
	int i, temp = 35000;

	for (i = 0; i < ARRAY_SIZE(zones); i++) {
		tz = thermal_zone_get_zone_by_name(zones[i]);
		if (!IS_ERR_OR_NULL(tz)) {
			if (thermal_zone_get_temp(tz, &temp) == 0 &&
			    temp > 10000 && temp < 100000) {
				last_board_temp_mc = temp;
				return temp;
			}
		}
	}
	return last_board_temp_mc;
}

static int nabu_sample_cpu_load(int first_cpu, int last_cpu,
				u64 *prev_busy, u64 *prev_total)
{
	u64 busy = 0, total = 0, db, dt;
	int cpu;

	for (cpu = first_cpu; cpu <= last_cpu; cpu++) {
		struct kernel_cpustat kcs;
		u64 c_busy, c_idle;

		if (cpu >= nr_cpu_ids || !cpu_online(cpu) || cpu_isolated(cpu))
			continue;
		kcs = kcpustat_cpu(cpu);
		c_busy = kcs.cpustat[CPUTIME_USER] +
			 kcs.cpustat[CPUTIME_NICE] +
			 kcs.cpustat[CPUTIME_SYSTEM] +
			 kcs.cpustat[CPUTIME_IRQ] +
			 kcs.cpustat[CPUTIME_SOFTIRQ] +
			 kcs.cpustat[CPUTIME_STEAL];
		c_idle = kcs.cpustat[CPUTIME_IDLE] +
			 kcs.cpustat[CPUTIME_IOWAIT];
		busy += c_busy;
		total += c_busy + c_idle;
	}

	if (*prev_total == 0 || total <= *prev_total || busy < *prev_busy) {
		*prev_busy = busy;
		*prev_total = total;
		return 0;
	}

	db = busy - *prev_busy;
	dt = total - *prev_total;
	*prev_busy = busy;
	*prev_total = total;

	if (dt == 0)
		return 0;
	return (int)min_t(u64, 100ULL, div64_u64(db * 100ULL, dt));
}

static void nabu_set_core_parking(unsigned int min4, unsigned int max4,
				  unsigned int min7, unsigned int max7)
{
#ifdef CONFIG_SCHED_CORE_CTL
	nabu_core_ctl_set_limits(4, min4, max4);
	nabu_core_ctl_set_limits(7, min7, max7);
#else
	/* Direct balanced sched_isolate_cpu / sched_unisolate_cpu for AOSP (!CORE_CTL) */
	int cpu;
	unsigned int want_iso = 0;

	/* Park highest Big cores first: max4=0 -> iso 4,5,6; max4=1 -> iso 5,6; max4=2 -> iso 6 */
	for (cpu = 4; cpu <= 6; cpu++) {
		if ((unsigned int)(cpu - 4) >= max4)
			want_iso |= (1U << cpu);
	}
	if (max7 == 0)
		want_iso |= (1U << 7);

	for (cpu = 4; cpu <= 7; cpu++) {
		bool should_iso = !!(want_iso & (1U << cpu));
		bool is_ours = !!(nabu_iso_mask & (1U << cpu));

		if (should_iso && !is_ours && cpu_online(cpu)) {
			if (sched_isolate_cpu(cpu) == 0)
				nabu_iso_mask |= (1U << cpu);
		} else if (!should_iso && is_ours) {
			if (sched_unisolate_cpu(cpu) == 0)
				nabu_iso_mask &= ~(1U << cpu);
		}
	}
#endif
}

static void nabu_count_active_heavy_cores(int *big_act, int *prime_act)
{
	int c, b = 0, p = 0;

	for (c = 4; c <= 6; c++) {
		if (cpu_online(c) && !cpu_isolated(c))
			b++;
	}
	if (cpu_online(7) && !cpu_isolated(7))
		p = 1;
	*big_act = b;
	*prime_act = p;
}

static void nabu_apply_devfreq_for_mode(enum nabu_mode mode)
{
	if (mode == NABU_MODE_GAME && gm_boost_clamped) {
		nabu_devfreq_set_floor("cpu-llcc-ddr-bw", 7980UL, 7980UL);
		nabu_devfreq_set_floor("gpubw", 7980UL, 7980UL);
		nabu_devfreq_set_floor("cpu-cpu-llcc-bw", 9155UL, 15258UL);
		nabu_devfreq_set_floor("cpu0-cpu-l3-lat", 902400000UL, 1612800000UL);
		nabu_devfreq_set_floor("cpu4-cpu-l3-lat", 1075200000UL, 1612800000UL);
		nabu_devfreq_set_floor("cpu7-cpu-l3-lat", 1075200000UL, 1612800000UL);
		nabu_devfreq_set_floor("cpu0-cpu-llcc-lat", 4577UL, 15258UL);
		nabu_devfreq_set_floor("cpu4-cpu-llcc-lat", 6881UL, 15258UL);
		nabu_devfreq_set_floor("cpu7-cpu-llcc-lat", 6881UL, 15258UL);
	} else {
		unsigned long ddr_min = (mode == NABU_MODE_NORMAL || mode == NABU_MODE_NORMAL_BOOST)
					? (unsigned long)gm_ddr_floor : 0UL;
		unsigned long llcc_min = (ddr_min >= 5472UL) ? 4577UL : 0UL;

		nabu_devfreq_set_floor("cpu-llcc-ddr-bw", ddr_min, 7980UL);
		nabu_devfreq_set_floor("gpubw", ddr_min, 7980UL);
		nabu_devfreq_set_floor("cpu-cpu-llcc-bw", llcc_min, 15258UL);
		nabu_devfreq_set_floor("cpu0-cpu-l3-lat", 0UL, 1612800000UL);
		nabu_devfreq_set_floor("cpu4-cpu-l3-lat", 0UL, 1612800000UL);
		nabu_devfreq_set_floor("cpu7-cpu-l3-lat", 0UL, 1612800000UL);
		nabu_devfreq_set_floor("cpu0-cpu-llcc-lat", 0UL, 15258UL);
		nabu_devfreq_set_floor("cpu4-cpu-llcc-lat", 0UL, 15258UL);
		nabu_devfreq_set_floor("cpu7-cpu-llcc-lat", 0UL, 15258UL);
	}
}

static int nabu_cpufreq_notifier_cb(struct notifier_block *nb,
				    unsigned long val, void *data)
{
	struct cpufreq_policy *policy = data;
	unsigned int min_f, max_f;

	if (val != CPUFREQ_ADJUST || !policy)
		return NOTIFY_OK;

	switch (cur_mode) {
	case NABU_MODE_SLEEP:
		if (policy->cpu < 4) {
			min_f = 300000;
			max_f = 1113600;
		} else if (policy->cpu < 7) {
			min_f = 710400;
			max_f = 1056000;
		} else {
			min_f = 825600;
			max_f = 1056000;
		}
		break;

	case NABU_MODE_VIDEO:
		if (gm_video_profile == 1) {
			/* Balanced 4K */
			if (policy->cpu < 4) {
				min_f = 300000;
				max_f = 1785600;
			} else if (policy->cpu < 7) {
				min_f = 710400;
				max_f = 1804800;
			} else {
				min_f = 825600;
				max_f = 1286400;
			}
		} else if (gm_video_profile == 2) {
			/* Max Eco */
			if (policy->cpu < 4) {
				min_f = 300000;
				max_f = 1478400;
			} else if (policy->cpu < 7) {
				min_f = 710400;
				max_f = 1171200;
			} else {
				min_f = 825600;
				max_f = 1171200;
			}
		} else {
			/* Eco 4K (default): E-cores full range, Big capped light if assist wakes */
			if (policy->cpu < 4) {
				min_f = 300000;
				max_f = 1785600;
			} else if (policy->cpu < 7) {
				min_f = 710400;
				max_f = 1497600;
			} else {
				min_f = 825600;
				max_f = 1286400;
			}
		}
		break;

	case NABU_MODE_GAME:
		if (policy->cpu < 4) {
			min_f = gm_boost_clamped ? 1036800 : 300000;
			max_f = 1785600;
		} else if (policy->cpu < 7) {
			min_f = gm_boost_clamped ? 2419200 : 710400;
			max_f = 2419200;
		} else {
			min_f = gm_boost_clamped ? 2956800 : 825600;
			max_f = 2956800;
		}
		break;

	case NABU_MODE_NORMAL_BOOST:
		if (policy->cpu < 4) {
			min_f = 300000;
			max_f = 1785600;
		} else if (policy->cpu < 7) {
			min_f = 710400;
			max_f = 2419200;
		} else {
			min_f = 825600;
			max_f = 2956800;
		}
		break;

	case NABU_MODE_NORMAL:
	default:
		if (policy->cpu < 4) {
			min_f = 300000;
			max_f = 1785600;
		} else if (policy->cpu < 7) {
			min_f = 710400;
			max_f = 1612800;
		} else {
			min_f = 825600;
			max_f = 1612800;
		}
		break;
	}

	if (policy->cpuinfo.max_freq < max_f)
		max_f = policy->cpuinfo.max_freq;
	if (policy->cpuinfo.min_freq > min_f)
		min_f = policy->cpuinfo.min_freq;
	if (min_f > max_f)
		min_f = max_f;

	cpufreq_verify_within_limits(policy, min_f, max_f);
	return NOTIFY_OK;
}

static struct notifier_block nabu_cpufreq_nb = {
	.notifier_call = nabu_cpufreq_notifier_cb,
};

static void nabu_refresh_cpu_policies(void)
{
	static const int leaders[] = { 0, 4, 7 };
	int i;

	for (i = 0; i < ARRAY_SIZE(leaders); i++) {
		if (cpu_online(leaders[i]))
			cpufreq_update_policy(leaders[i]);
	}
}

static void nabu_apply_gpu_for_mode(enum nabu_mode mode)
{
	switch (mode) {
	case NABU_MODE_SLEEP:
		nabu_set_adrenoboost(0);
		nabu_kgsl_set_profile(257000000U, false, 50U);
		break;
	case NABU_MODE_VIDEO:
		nabu_set_adrenoboost(0);
		if (gm_video_profile == 1)
			nabu_kgsl_set_profile(499200000U, false, 64U);
		else if (gm_video_profile == 2)
			nabu_kgsl_set_profile(257000000U, false, 50U);
		else
			nabu_kgsl_set_profile(345000000U, false, 50U);
		break;
	case NABU_MODE_GAME:
		nabu_set_adrenoboost(gm_game_adrenoboost);
		nabu_kgsl_set_profile(692000000U, true, 150U);
		break;
	case NABU_MODE_NORMAL_BOOST:
		nabu_set_adrenoboost(1);
		nabu_kgsl_set_profile(692000000U, false, 80U);
		break;
	case NABU_MODE_NORMAL:
	default:
		nabu_set_adrenoboost(0);
		nabu_kgsl_set_profile(499200000U, false, 64U);
		break;
	}
}

static void nabu_apply_cores_for_mode(enum nabu_mode mode)
{
	switch (mode) {
	case NABU_MODE_SLEEP:
		if (core_boost_held) {
			core_ctl_set_boost(false);
			core_boost_held = false;
		}
		if (gm_deep_sleep)
			nabu_set_core_parking(0, 0, 0, 0);
		else
			nabu_set_core_parking(0, 2, 0, 0);
		break;

	case NABU_MODE_VIDEO:
		if (core_boost_held) {
			core_ctl_set_boost(false);
			core_boost_held = false;
		}
		if (gm_video_profile == 1)
			nabu_set_core_parking(0, 1, 0, 0);
		else if (gm_video_profile == 2)
			nabu_set_core_parking(0, 0, 0, 0);
		else
			nabu_set_core_parking(0, video_assist_big ? 1 : 0, 0, 0);
		break;

	case NABU_MODE_GAME:
		nabu_set_core_parking(3, 3, 1, 1);
		if (gm_core_isolation && !core_boost_held) {
			if (core_ctl_set_boost(true) == 0)
				core_boost_held = true;
			msleep(40);
		}
		break;

	case NABU_MODE_NORMAL_BOOST:
		if (core_boost_held) {
			core_ctl_set_boost(false);
			core_boost_held = false;
		}
		nabu_set_core_parking(2, 3, 1, 1);
		break;

	case NABU_MODE_NORMAL:
	default:
		if (core_boost_held) {
			core_ctl_set_boost(false);
			core_boost_held = false;
		}
		nabu_set_core_parking(0, 2, 0, 0);
		break;
	}
}

static bool nabu_is_ignored_pkg(const char *cmd)
{
	int i;

	if (!cmd || !cmd[0])
		return true;
	for (i = 0; i < ARRAY_SIZE(ignored_pkgs); i++) {
		if (!strncmp(cmd, ignored_pkgs[i], strlen(ignored_pkgs[i])))
			return true;
	}
	return false;
}

static bool nabu_matches_list(const char *list, const char *cmd)
{
	const char *p = list;
	size_t cmd_len;

	if (!list || !cmd || !cmd[0])
		return false;
	cmd_len = strlen(cmd);

	while (*p) {
		const char *end;
		size_t tok_len;

		while (*p == ',' || *p == '\n' || *p == '\r' || *p == ' ' || *p == '\t')
			p++;
		if (!*p)
			break;
		end = p;
		while (*end && *end != ',' && *end != '\n' && *end != '\r' &&
		       *end != ' ' && *end != '\t')
			end++;
		tok_len = end - p;
		if (tok_len > 2 && tok_len <= cmd_len &&
		    !strncmp(cmd, p, tok_len) &&
		    (cmd[tok_len] == '\0' || cmd[tok_len] == ':'))
			return true;
		p = end;
	}
	return false;
}

static bool nabu_has_game_engine_vma(struct task_struct *task)
{
	struct mm_struct *mm;
	struct vm_area_struct *vma;
	char *buf;
	bool found = false;
	int i;

	mm = get_task_mm(task);
	if (!mm)
		return false;

	buf = kmalloc(256, GFP_KERNEL);
	if (!buf) {
		mmput(mm);
		return false;
	}

	down_read(&mm->mmap_sem);
	for (vma = mm->mmap; vma; vma = vma->vm_next) {
		char *path;

		if (!vma->vm_file || !(vma->vm_flags & VM_EXEC))
			continue;
		path = d_path(&vma->vm_file->f_path, buf, 256);
		if (IS_ERR(path))
			continue;
		for (i = 0; i < ARRAY_SIZE(engine_libs); i++) {
			if (strstr(path, engine_libs[i])) {
				found = true;
				break;
			}
		}
		if (found)
			break;
	}
	up_read(&mm->mmap_sem);

	kfree(buf);
	mmput(mm);
	return found;
}

static u64 nabu_lookup_prev_rt(pid_t tid)
{
	int i;

	for (i = 0; i < prev_rt_cnt; i++) {
		if (prev_rts[i].tid == tid)
			return prev_rts[i].last_rt;
	}
	return 0;
}

static void nabu_pin_game_threads(struct task_struct *leader)
{
	struct task_struct *t;
	static struct task_struct *threads[NABU_MAX_THREADS];
	static u64 scores[NABU_MAX_THREADS];
	static struct tid_rt_entry next_rts[NABU_MAX_THREADS];
	int cnt = 0, i;
	int top1 = -1, top2 = -1;
	u64 max1 = 0, max2 = 0;
	struct cpumask mask45, allowed, target;

	if (!gm_core_isolation || !leader)
		return;

	rcu_read_lock();
	for_each_thread(leader, t) {
		if (cnt >= NABU_MAX_THREADS)
			break;
		if (t->flags & PF_EXITING)
			continue;
		get_task_struct(t);
		threads[cnt] = t;
		next_rts[cnt].tid = t->pid;
		next_rts[cnt].last_rt = t->se.sum_exec_runtime;
		{
			u64 prev = nabu_lookup_prev_rt(t->pid);
			u64 delta = (t->se.sum_exec_runtime >= prev) ?
				    (t->se.sum_exec_runtime - prev) :
				    t->se.sum_exec_runtime;
			scores[cnt] = (prev > 0) ? delta : t->se.sum_exec_runtime;
		}
		cnt++;
	}
	rcu_read_unlock();

	for (i = 0; i < cnt; i++) {
		if (scores[i] > max1) {
			max2 = max1;
			top2 = top1;
			max1 = scores[i];
			top1 = i;
		} else if (scores[i] > max2) {
			max2 = scores[i];
			top2 = i;
		}
	}

	cpumask_clear(&mask45);
	cpumask_set_cpu(4, &mask45);
	cpumask_set_cpu(5, &mask45);

	active_top_tid = (top1 >= 0) ? threads[top1]->pid : 0;
	active_gfx_tid = (top2 >= 0) ? threads[top2]->pid : 0;

	for (i = 0; i < cnt; i++) {
		t = threads[i];
		cpuset_cpus_allowed(t, &allowed);
		if (i == top1 && cpumask_test_cpu(7, &allowed)) {
			set_cpus_allowed_ptr(t, cpumask_of(7));
			set_user_nice(t, -15);
		} else if (i == top2 && cpumask_test_cpu(6, &allowed)) {
			set_cpus_allowed_ptr(t, cpumask_of(6));
			set_user_nice(t, -12);
		} else {
			cpumask_and(&target, &mask45, &allowed);
			if (!cpumask_empty(&target))
				set_cpus_allowed_ptr(t, &target);
			set_user_nice(t, -10);
		}
		put_task_struct(t);
	}

	prev_rt_cnt = cnt;
	memcpy(prev_rts, next_rts, cnt * sizeof(struct tid_rt_entry));
}

static void nabu_steer_other_apps(pid_t game_pid, bool exile_to_ecores)
{
	struct task_struct *p, *t;
	static struct task_struct *procs[NABU_MAX_BG_PROCS];
	int cnt = 0, i;
	struct cpumask emask, allowed, target;

	cpumask_clear(&emask);
	cpumask_set_cpu(0, &emask);
	cpumask_set_cpu(1, &emask);
	cpumask_set_cpu(2, &emask);

	rcu_read_lock();
	for_each_process(p) {
		uid_t uid;

		if (cnt >= NABU_MAX_BG_PROCS)
			break;
		if ((p->flags & PF_KTHREAD) || (p->flags & PF_EXITING))
			continue;
		if (game_pid > 0 && p->tgid == game_pid)
			continue;
		uid = from_kuid(&init_user_ns, task_uid(p));
		if (uid < 10000)
			continue;
		get_task_struct(p);
		procs[cnt++] = p;
	}
	rcu_read_unlock();

	for (i = 0; i < cnt; i++) {
		static struct task_struct *threads[32];
		int tcnt = 0, j;

		p = procs[i];
		rcu_read_lock();
		for_each_thread(p, t) {
			if (tcnt >= 32)
				break;
			if (t->flags & PF_EXITING)
				continue;
			get_task_struct(t);
			threads[tcnt++] = t;
		}
		rcu_read_unlock();

		for (j = 0; j < tcnt; j++) {
			t = threads[j];
			cpuset_cpus_allowed(t, &allowed);
			if (exile_to_ecores) {
				cpumask_and(&target, &emask, &allowed);
				if (!cpumask_empty(&target))
					set_cpus_allowed_ptr(t, &target);
			} else if (!cpumask_empty(&allowed)) {
				set_cpus_allowed_ptr(t, &allowed);
			}
			put_task_struct(t);
		}
		put_task_struct(p);
	}
}

static int nabu_reclaim_background_apps(pid_t game_pid)
{
	struct task_struct *p;
	static struct task_struct *procs[NABU_MAX_BG_PROCS];
	int cnt = 0, reclaimed = 0, i;

	rcu_read_lock();
	for_each_process(p) {
		uid_t uid;
		short adj;

		if (cnt >= NABU_MAX_BG_PROCS)
			break;
		if ((p->flags & PF_KTHREAD) || (p->flags & PF_EXITING))
			continue;
		if (game_pid > 0 && p->tgid == game_pid)
			continue;
		uid = from_kuid(&init_user_ns, task_uid(p));
		if (uid < 10000)
			continue;
		adj = p->signal ? p->signal->oom_score_adj : 0;
		if (adj < 200)
			continue;
		get_task_struct(p);
		procs[cnt++] = p;
	}
	rcu_read_unlock();

	for (i = 0; i < cnt; i++) {
		if (!(procs[i]->flags & PF_EXITING)) {
			if (nabu_reclaim_task_anon(procs[i]) >= 0)
				reclaimed++;
		}
		put_task_struct(procs[i]);
	}

	last_reclaimed_procs = reclaimed;
	return reclaimed;
}

static void nabu_apply_state_hw(enum nabu_mode new_mode)
{
	enum nabu_mode old_mode = cur_mode;

	WRITE_ONCE(cur_mode, new_mode);

	if (old_mode != new_mode) {
		pending_active = false;
		boost_calm_active = false;
	}
	if (old_mode == NABU_MODE_GAME && new_mode != NABU_MODE_GAME) {
		gm_boost_clamped = false;
		active_top_tid = 0;
		active_gfx_tid = 0;
		prev_rt_cnt = 0;
		nabu_steer_other_apps(0, false);
	}
	if (new_mode != NABU_MODE_VIDEO) {
		video_assist_big = false;
		video_hot_ticks = 0;
		video_calm_ticks = 0;
	}
	if (new_mode != NABU_MODE_NORMAL_BOOST)
		boost_calm_active = false;

	nabu_apply_cores_for_mode(new_mode);
	nabu_refresh_cpu_policies();
	nabu_apply_gpu_for_mode(new_mode);
	nabu_apply_devfreq_for_mode(new_mode);

	if (old_mode != new_mode) {
		pr_info("nabu_super: %s -> %s (pkg=%s, pid=%d, cpu=%d%%, gpu=%d%%)\n",
			nabu_mode_names[old_mode], nabu_mode_names[new_mode],
			active_pkg, active_pid, last_cpu_load, last_gpu_load);
	}
}

static void nabu_enter_gamemode(struct task_struct *game, const char *pkg)
{
	int bdt = nabu_read_board_temp_mc();

	active_pid = game->tgid;
	strlcpy(active_pkg, pkg, sizeof(active_pkg));
	repin_ticks = 0;
	prev_rt_cnt = 0;
	gm_boost_clamped = gm_top_boost && (bdt < gm_max_board_temp_mc);

	nabu_apply_state_hw(NABU_MODE_GAME);

	if (gm_core_isolation) {
		nabu_steer_other_apps(active_pid, true);
		nabu_pin_game_threads(game);
	}
	if (gm_bg_reclaim)
		nabu_reclaim_background_apps(active_pid);

	pr_info("nabu_super: GAME ON -> %s (pid=%d, top_tid=%d, gfx_tid=%d, reclaimed=%d, board=%d)\n",
		active_pkg, active_pid, active_top_tid, active_gfx_tid,
		last_reclaimed_procs, bdt);
}

enum nabu_scan_kind {
	SCAN_NONE = 0,
	SCAN_VIDEO,
	SCAN_GAME,
};

static enum nabu_scan_kind nabu_scan_top_app(struct task_struct **out_task,
					     char *out_pkg, size_t out_len)
{
	struct task_struct *p;
	static struct task_struct *cands[NABU_MAX_CANDS];
	int cnt = 0, i;
	struct task_struct *video_task = NULL;
	char video_pkg[128] = { 0 };
	struct task_struct *game_task = NULL;
	char game_pkg[128] = { 0 };

	*out_task = NULL;
	out_pkg[0] = '\0';

	rcu_read_lock();
	for_each_process(p) {
		struct cgroup *cgrp;
		char cname[32];
		uid_t uid;
		short adj;

		if (cnt >= NABU_MAX_CANDS)
			break;
		if ((p->flags & PF_KTHREAD) || (p->flags & PF_EXITING))
			continue;
		uid = from_kuid(&init_user_ns, task_uid(p));
		if (uid < 10000)
			continue;
		/* Ignore IME keyboards (oom=200) and background services in top-app */
		adj = p->signal ? p->signal->oom_score_adj : 0;
		if (adj > 50)
			continue;
		cgrp = task_cgroup(p, cpuset_cgrp_id);
		if (!cgrp)
			continue;
		cgroup_name(cgrp, cname, sizeof(cname));
		if (strcmp(cname, "top-app") != 0)
			continue;
		get_task_struct(p);
		cands[cnt++] = p;
	}
	rcu_read_unlock();

	for (i = 0; i < cnt; i++) {
		char cmd[128] = { 0 };
		int len;
		bool is_game = false;
		bool is_video = false;

		p = cands[i];
		len = get_cmdline(p, cmd, sizeof(cmd) - 1);
		if (len <= 0)
			strlcpy(cmd, p->comm, sizeof(cmd));
		else
			cmd[min_t(int, len, sizeof(cmd) - 1)] = '\0';

		if (!game_task) {
			if (nabu_matches_list(gm_game_list, cmd)) {
				is_game = true;
			} else if (gm_auto_detect_engines &&
				   !nabu_is_ignored_pkg(cmd) &&
				   !nabu_matches_list(gm_video_list, cmd) &&
				   nabu_has_game_engine_vma(p)) {
				is_game = true;
			}
		}

		if (is_game) {
			game_task = p;
			strlcpy(game_pkg, cmd, sizeof(game_pkg));
			continue;
		}

		if (!video_task && nabu_matches_list(gm_video_list, cmd)) {
			is_video = true;
			video_task = p;
			strlcpy(video_pkg, cmd, sizeof(video_pkg));
			continue;
		}

		put_task_struct(p);
	}

	if (game_task) {
		if (video_task)
			put_task_struct(video_task);
		*out_task = game_task;
		strlcpy(out_pkg, game_pkg, out_len);
		return SCAN_GAME;
	}
	if (video_task) {
		*out_task = video_task;
		strlcpy(out_pkg, video_pkg, out_len);
		return SCAN_VIDEO;
	}
	return SCAN_NONE;
}

static void nabu_clear_pending(void)
{
	pending_active = false;
}

static bool nabu_delay_elapsed(enum nabu_mode target)
{
	unsigned long delay = msecs_to_jiffies(gm_mode_delay_sec * 1000U);

	if (gm_mode_delay_sec == 0) {
		pending_active = false;
		return true;
	}
	if (!pending_active || pending_mode != target) {
		pending_mode = target;
		pending_since = jiffies;
		pending_active = true;
		return false;
	}
	if (time_after_eq(jiffies, pending_since + delay)) {
		pending_active = false;
		return true;
	}
	return false;
}

static bool nabu_touch_recent(void)
{
	unsigned long delay;
	unsigned long lt;

	if (gm_mode_delay_sec == 0)
		return false;
	delay = msecs_to_jiffies(gm_mode_delay_sec * 1000U);
	lt = READ_ONCE(last_touch_jiffies);
	return time_before(jiffies, lt + delay);
}

static void nabu_run_normal_adaptive(bool recently_touched)
{
	int cload = nabu_sample_cpu_load(0, 5, &prev_busy_norm, &prev_total_norm);
	unsigned long delay = msecs_to_jiffies(gm_mode_delay_sec * 1000U);

	last_cpu_load = cload;
	if (cur_mode != NABU_MODE_NORMAL && cur_mode != NABU_MODE_NORMAL_BOOST) {
		nabu_apply_state_hw(gm_adaptive_boost ?
				    NABU_MODE_NORMAL_BOOST : NABU_MODE_NORMAL);
		return;
	}
	if (!gm_adaptive_boost) {
		if (cur_mode == NABU_MODE_NORMAL_BOOST)
			nabu_apply_state_hw(NABU_MODE_NORMAL);
		return;
	}
	if (cur_mode == NABU_MODE_NORMAL) {
		if (cload >= 65 || last_gpu_load >= 55) {
			boost_calm_active = false;
			nabu_apply_state_hw(NABU_MODE_NORMAL_BOOST);
		}
	} else {
		if (!recently_touched && cload < 40 && last_gpu_load < 35) {
			if (gm_mode_delay_sec == 0) {
				boost_calm_active = false;
				nabu_apply_state_hw(NABU_MODE_NORMAL);
			} else if (!boost_calm_active) {
				boost_calm_active = true;
				boost_calm_since = jiffies;
			} else if (time_after_eq(jiffies, boost_calm_since + delay)) {
				boost_calm_active = false;
				nabu_apply_state_hw(NABU_MODE_NORMAL);
			}
		} else {
			boost_calm_active = false;
		}
	}
}

static void nabu_schedule_next_poll(void)
{
	unsigned int ms = NABU_POLL_NORMAL_MS;

	if (!READ_ONCE(gm_enabled) || !READ_ONCE(screen_on))
		return;
	if (cur_mode == NABU_MODE_GAME)
		ms = NABU_POLL_GAME_MS;
	else if (cur_mode == NABU_MODE_VIDEO)
		ms = NABU_POLL_VIDEO_MS;

	mod_delayed_work(system_unbound_wq, &nabu_poll_work,
			 msecs_to_jiffies(ms));
}

static void nabu_poll_fn(struct work_struct *work)
{
	struct task_struct *top_task = NULL;
	char pkg[128] = { 0 };
	enum nabu_scan_kind kind;
	bool recently_touched;

	mutex_lock(&nabu_lock);
	WRITE_ONCE(touch_wake_pending, 0);

	if (!READ_ONCE(screen_on)) {
		unsigned long delay = msecs_to_jiffies(gm_mode_delay_sec * 1000U);
		unsigned long off_at = READ_ONCE(screen_off_jiffies);

		if (cur_mode != NABU_MODE_SLEEP && gm_mode_delay_sec > 0 &&
		    time_before(jiffies, off_at + delay)) {
			unsigned long rem = (off_at + delay) - jiffies;

			pending_mode = NABU_MODE_SLEEP;
			pending_since = off_at;
			pending_active = true;
			mod_delayed_work(system_unbound_wq, &nabu_poll_work, rem);
			mutex_unlock(&nabu_lock);
			return;
		}
		active_pid = 0;
		strlcpy(active_pkg, "none", sizeof(active_pkg));
		nabu_clear_pending();
		if (cur_mode != NABU_MODE_SLEEP)
			nabu_apply_state_hw(NABU_MODE_SLEEP);
		mutex_unlock(&nabu_lock);
		return;
	}

	if (!gm_enabled) {
		active_pid = 0;
		strlcpy(active_pkg, "none", sizeof(active_pkg));
		nabu_clear_pending();
		if (cur_mode != NABU_MODE_NORMAL_BOOST)
			nabu_apply_state_hw(NABU_MODE_NORMAL_BOOST);
		mutex_unlock(&nabu_lock);
		return;
	}

	last_gpu_load = nabu_kgsl_get_load();
	recently_touched = nabu_touch_recent();
	kind = nabu_scan_top_app(&top_task, pkg, sizeof(pkg));

	if (gm_video_force) {
		int eload = nabu_sample_cpu_load(0, 3, &prev_busy_ecore, &prev_total_ecore);

		last_cpu_load = eload;
		nabu_clear_pending();
		if (kind == SCAN_VIDEO && top_task) {
			active_pid = top_task->tgid;
			strlcpy(active_pkg, pkg, sizeof(active_pkg));
		} else {
			active_pid = 0;
			strlcpy(active_pkg, "manual-video", sizeof(active_pkg));
		}
		if (top_task)
			put_task_struct(top_task);

		if (cur_mode != NABU_MODE_VIDEO) {
			video_assist_big = false;
			video_hot_ticks = 0;
			video_calm_ticks = 0;
			nabu_apply_state_hw(NABU_MODE_VIDEO);
		} else if (gm_video_profile == 0) {
			if (!video_assist_big && eload >= 88) {
				video_hot_ticks++;
				video_calm_ticks = 0;
				if (video_hot_ticks >= 2) {
					video_assist_big = true;
					video_hot_ticks = 0;
					nabu_apply_cores_for_mode(NABU_MODE_VIDEO);
				}
			} else if (video_assist_big && eload < 60) {
				video_calm_ticks++;
				video_hot_ticks = 0;
				if (video_calm_ticks >= 3) {
					video_assist_big = false;
					video_calm_ticks = 0;
					nabu_apply_cores_for_mode(NABU_MODE_VIDEO);
				}
			} else {
				video_hot_ticks = 0;
				video_calm_ticks = 0;
			}
		}
	} else if (kind == SCAN_GAME && top_task) {
		if (cur_mode == NABU_MODE_GAME) {
			nabu_clear_pending();
			if (top_task->tgid != active_pid) {
				nabu_enter_gamemode(top_task, pkg);
			} else {
				int bdt = nabu_read_board_temp_mc();

				if (gm_boost_clamped && bdt >= gm_max_board_temp_mc) {
					gm_boost_clamped = false;
					nabu_refresh_cpu_policies();
					nabu_apply_devfreq_for_mode(NABU_MODE_GAME);
					pr_info("nabu_super: thermal guard (%d mC), dropping top boost\n", bdt);
				} else if (!gm_boost_clamped && gm_top_boost &&
					   bdt <= gm_max_board_temp_mc - 3000) {
					gm_boost_clamped = true;
					nabu_refresh_cpu_policies();
					nabu_apply_devfreq_for_mode(NABU_MODE_GAME);
				}

				repin_ticks++;
				if (repin_ticks >= 5) {
					if (gm_core_isolation) {
						nabu_pin_game_threads(top_task);
						nabu_steer_other_apps(active_pid, true);
					}
					if (gm_boost_clamped)
						nabu_apply_devfreq_for_mode(NABU_MODE_GAME);
					repin_ticks = 0;
				}
			}
		} else {
			if (nabu_delay_elapsed(NABU_MODE_GAME)) {
				nabu_enter_gamemode(top_task, pkg);
			} else {
				active_pid = 0;
				strlcpy(active_pkg, "none", sizeof(active_pkg));
				nabu_run_normal_adaptive(recently_touched);
			}
		}
		put_task_struct(top_task);
	} else if (kind == SCAN_VIDEO && top_task) {
		if (cur_mode == NABU_MODE_VIDEO) {
			if (recently_touched) {
				/* User touched screen (swipe/minimize/scroll): wake instantly
				 * into NORMAL_BOOST so gestures never lag, then wait 15s idle
				 * before returning to VIDEO eco. */
				active_pid = 0;
				strlcpy(active_pkg, "none", sizeof(active_pkg));
				nabu_apply_state_hw(gm_adaptive_boost ?
						    NABU_MODE_NORMAL_BOOST : NABU_MODE_NORMAL);
				pending_mode = NABU_MODE_VIDEO;
				pending_since = READ_ONCE(last_touch_jiffies);
				pending_active = true;
			} else {
				int eload = nabu_sample_cpu_load(0, 3, &prev_busy_ecore,
								 &prev_total_ecore);

				last_cpu_load = eload;
				active_pid = top_task->tgid;
				strlcpy(active_pkg, pkg, sizeof(active_pkg));
				nabu_clear_pending();

				if (gm_video_profile == 0) {
					if (!video_assist_big && eload >= 88) {
						video_hot_ticks++;
						video_calm_ticks = 0;
						if (video_hot_ticks >= 2) {
							video_assist_big = true;
							video_hot_ticks = 0;
							nabu_apply_cores_for_mode(NABU_MODE_VIDEO);
						}
					} else if (video_assist_big && eload < 60) {
						video_calm_ticks++;
						video_hot_ticks = 0;
						if (video_calm_ticks >= 3) {
							video_assist_big = false;
							video_calm_ticks = 0;
							nabu_apply_cores_for_mode(NABU_MODE_VIDEO);
						}
					} else {
						video_hot_ticks = 0;
						video_calm_ticks = 0;
					}
				}
			}
		} else if (cur_mode == NABU_MODE_GAME) {
			/* Hold GAME for gm_mode_delay_sec before tearing down */
			if (nabu_delay_elapsed(NABU_MODE_NORMAL)) {
				active_pid = 0;
				strlcpy(active_pkg, "none", sizeof(active_pkg));
				nabu_apply_state_hw(gm_adaptive_boost ?
						    NABU_MODE_NORMAL_BOOST : NABU_MODE_NORMAL);
			}
		} else {
			if (cur_mode == NABU_MODE_SLEEP) {
				active_pid = 0;
				strlcpy(active_pkg, "none", sizeof(active_pkg));
				nabu_apply_state_hw(gm_adaptive_boost ?
						    NABU_MODE_NORMAL_BOOST : NABU_MODE_NORMAL);
			}
			if (recently_touched) {
				/* Keep resetting VIDEO countdown while user interacts with browser */
				active_pid = 0;
				strlcpy(active_pkg, "none", sizeof(active_pkg));
				pending_mode = NABU_MODE_VIDEO;
				pending_since = READ_ONCE(last_touch_jiffies);
				pending_active = true;
				nabu_run_normal_adaptive(true);
			} else if (nabu_delay_elapsed(NABU_MODE_VIDEO)) {
				active_pid = top_task->tgid;
				strlcpy(active_pkg, pkg, sizeof(active_pkg));
				video_assist_big = false;
				video_hot_ticks = 0;
				video_calm_ticks = 0;
				nabu_apply_state_hw(NABU_MODE_VIDEO);
			} else {
				active_pid = 0;
				strlcpy(active_pkg, "none", sizeof(active_pkg));
				nabu_run_normal_adaptive(false);
			}
		}
		put_task_struct(top_task);
	} else {
		/* SCAN_NONE: launcher / normal apps */
		if (cur_mode == NABU_MODE_GAME) {
			if (nabu_delay_elapsed(NABU_MODE_NORMAL)) {
				active_pid = 0;
				strlcpy(active_pkg, "none", sizeof(active_pkg));
				nabu_apply_state_hw(gm_adaptive_boost ?
						    NABU_MODE_NORMAL_BOOST : NABU_MODE_NORMAL);
			}
		} else if (cur_mode == NABU_MODE_VIDEO || cur_mode == NABU_MODE_SLEEP) {
			/* Left video app or woke from sleep: wake straight to NORMAL_BOOST */
			active_pid = 0;
			strlcpy(active_pkg, "none", sizeof(active_pkg));
			nabu_clear_pending();
			nabu_apply_state_hw(gm_adaptive_boost ?
					    NABU_MODE_NORMAL_BOOST : NABU_MODE_NORMAL);
		} else {
			active_pid = 0;
			strlcpy(active_pkg, "none", sizeof(active_pkg));
			nabu_clear_pending();
			nabu_run_normal_adaptive(recently_touched);
		}
	}

	mutex_unlock(&nabu_lock);
	nabu_schedule_next_poll();
}

static void nabu_input_event(struct input_handle *handle,
			     unsigned int type, unsigned int code, int value)
{
	if (type == EV_SYN)
		return;
	if (type == EV_KEY && code == BTN_TOUCH && value == 0)
		return;
	if (type == EV_ABS && code == ABS_MT_TRACKING_ID && value < 0)
		return;

	WRITE_ONCE(last_touch_jiffies, jiffies);

	/* Instant zero-lag wakeup from VIDEO eco on first finger contact */
	if (READ_ONCE(cur_mode) == NABU_MODE_VIDEO &&
	    !READ_ONCE(gm_video_force) &&
	    READ_ONCE(screen_on) &&
	    READ_ONCE(gm_enabled)) {
		if (cmpxchg(&touch_wake_pending, 0, 1) == 0)
			mod_delayed_work(system_unbound_wq, &nabu_poll_work, 0);
	}
}

static int nabu_input_connect(struct input_handler *handler,
			      struct input_dev *dev,
			      const struct input_device_id *id)
{
	struct input_handle *handle;
	int error;

	handle = kzalloc(sizeof(*handle), GFP_KERNEL);
	if (!handle)
		return -ENOMEM;

	handle->dev = dev;
	handle->handler = handler;
	handle->name = "nabu_super_touch";

	error = input_register_handle(handle);
	if (error)
		goto err_free;

	error = input_open_device(handle);
	if (error)
		goto err_unreg;

	return 0;

err_unreg:
	input_unregister_handle(handle);
err_free:
	kfree(handle);
	return error;
}

static void nabu_input_disconnect(struct input_handle *handle)
{
	input_close_device(handle);
	input_unregister_handle(handle);
	kfree(handle);
}

static const struct input_device_id nabu_input_ids[] = {
	/* Multi-touch touchscreen */
	{
		.flags = INPUT_DEVICE_ID_MATCH_EVBIT |
			 INPUT_DEVICE_ID_MATCH_ABSBIT,
		.evbit = { BIT_MASK(EV_ABS) },
		.absbit = { [BIT_WORD(ABS_MT_POSITION_X)] =
			    BIT_MASK(ABS_MT_POSITION_X) |
			    BIT_MASK(ABS_MT_POSITION_Y) },
	},
	/* Touchpad / stylus pointer */
	{
		.flags = INPUT_DEVICE_ID_MATCH_KEYBIT |
			 INPUT_DEVICE_ID_MATCH_ABSBIT,
		.keybit = { [BIT_WORD(BTN_TOUCH)] = BIT_MASK(BTN_TOUCH) },
		.absbit = { [BIT_WORD(ABS_X)] =
			    BIT_MASK(ABS_X) | BIT_MASK(ABS_Y) },
	},
	{ },
};

static struct input_handler nabu_input_handler = {
	.event		= nabu_input_event,
	.connect	= nabu_input_connect,
	.disconnect	= nabu_input_disconnect,
	.name		= "nabu_super_touch",
	.id_table	= nabu_input_ids,
};

static void nabu_boot_enforce_fn(struct work_struct *work)
{
	mutex_lock(&nabu_lock);
	boot_enforce_pass++;
	nabu_apply_state_hw(screen_on ? cur_mode : NABU_MODE_SLEEP);
	pr_info("nabu_super: v3.0 adaptive power profile enforced (pass=%d, state=%s)\n",
		boot_enforce_pass, nabu_mode_names[cur_mode]);
	mutex_unlock(&nabu_lock);

	if (boot_enforce_pass < 2) {
		queue_delayed_work(system_unbound_wq, &nabu_boot_work,
				   msecs_to_jiffies(25000));
	} else if (gm_enabled && screen_on) {
		nabu_schedule_next_poll();
	}
}

static int nabu_drm_notifier_cb(struct notifier_block *nb,
				unsigned long event, void *data)
{
	struct msm_drm_notifier *evdata = data;
	int *blank;

	if (event != MSM_DRM_EVENT_BLANK || !evdata || !evdata->data)
		return 0;

	blank = evdata->data;
	if (*blank == MSM_DRM_BLANK_UNBLANK) {
		WRITE_ONCE(screen_on, true);
		WRITE_ONCE(last_touch_jiffies, jiffies);
		mod_delayed_work(system_unbound_wq, &nabu_poll_work, 0);
	} else if (*blank == MSM_DRM_BLANK_POWERDOWN) {
		unsigned long delay = msecs_to_jiffies(READ_ONCE(gm_mode_delay_sec) * 1000U);

		WRITE_ONCE(screen_off_jiffies, jiffies);
		WRITE_ONCE(screen_on, false);
		mod_delayed_work(system_unbound_wq, &nabu_poll_work, delay);
	}
	return 0;
}

static struct notifier_block nabu_drm_nb = {
	.notifier_call = nabu_drm_notifier_cb,
};

/* ---------------- Sysfs Interface (/sys/kernel/nabu_super/) ---------------- */

static ssize_t version_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "NabuSuper-v3.0\n");
}

static ssize_t status_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	int bdt = nabu_read_board_temp_mc();
	int big_act = 0, prime_act = 0;
	char pend_buf[40] = "none";

	nabu_count_active_heavy_cores(&big_act, &prime_act);
	if (READ_ONCE(pending_active)) {
		enum nabu_mode pm = READ_ONCE(pending_mode);
		unsigned long ps = READ_ONCE(pending_since);
		unsigned long delay = msecs_to_jiffies(READ_ONCE(gm_mode_delay_sec) * 1000U);
		unsigned long target_j = ps + delay;
		unsigned int rem_s = time_before(jiffies, target_j) ?
			(jiffies_to_msecs(target_j - jiffies) + 999U) / 1000U : 0U;

		if ((unsigned int)pm < ARRAY_SIZE(nabu_mode_names))
			scnprintf(pend_buf, sizeof(pend_buf), "%s(%us)",
				  nabu_mode_names[pm], rem_s);
	}
	return scnprintf(buf, PAGE_SIZE,
		"STATE=%s\nPKG=%s\nPID=%d\nTOP_TID=%d\nGFX_TID=%d\n"
		"BOOST=%d\nISOLATION=%d\nRECLAIMED=%d\nBOARD_MC=%d\nDDR_FLOOR=%u\n"
		"CPU_LOAD=%d\nGPU_LOAD=%d\nACTIVE_BIG=%d\nACTIVE_PRIME=%d\n"
		"VIDEO_PROFILE=%u\nVIDEO_FORCE=%d\nMODE_DELAY_SEC=%u\nPENDING=%s\n",
		nabu_mode_names[cur_mode], active_pkg, active_pid,
		active_top_tid, active_gfx_tid, gm_boost_clamped ? 1 : 0,
		gm_core_isolation ? 1 : 0, last_reclaimed_procs, bdt, gm_ddr_floor,
		last_cpu_load, last_gpu_load, big_act, prime_act,
		gm_video_profile, gm_video_force ? 1 : 0,
		gm_mode_delay_sec, pend_buf);
}

#define NABU_BOOL_ATTR(_name, _var, _refresh_now) \
static ssize_t _name##_show(struct kobject *k, struct kobj_attribute *a, char *buf) \
{ \
	return scnprintf(buf, PAGE_SIZE, "%d\n", _var ? 1 : 0); \
} \
static ssize_t _name##_store(struct kobject *k, struct kobj_attribute *a, \
			     const char *buf, size_t count) \
{ \
	bool val; \
	if (kstrtobool(buf, &val)) \
		return -EINVAL; \
	mutex_lock(&nabu_lock); \
	_var = val; \
	if (_refresh_now) \
		nabu_apply_state_hw(READ_ONCE(screen_on) ? cur_mode : NABU_MODE_SLEEP); \
	if (READ_ONCE(screen_on)) \
		mod_delayed_work(system_unbound_wq, &nabu_poll_work, msecs_to_jiffies(100)); \
	mutex_unlock(&nabu_lock); \
	return count; \
} \
static struct kobj_attribute _name##_attr = __ATTR_RW(_name)

NABU_BOOL_ATTR(enabled, gm_enabled, true);
NABU_BOOL_ATTR(auto_detect_engines, gm_auto_detect_engines, false);
NABU_BOOL_ATTR(core_isolation, gm_core_isolation, false);
NABU_BOOL_ATTR(top_boost, gm_top_boost, false);
NABU_BOOL_ATTR(bg_reclaim, gm_bg_reclaim, false);
NABU_BOOL_ATTR(adaptive_boost, gm_adaptive_boost, false);
NABU_BOOL_ATTR(deep_sleep, gm_deep_sleep, false);
NABU_BOOL_ATTR(video_force, gm_video_force, false);

static ssize_t video_profile_show(struct kobject *k, struct kobj_attribute *a, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%u\n", gm_video_profile);
}

static ssize_t video_profile_store(struct kobject *k, struct kobj_attribute *a,
				   const char *buf, size_t count)
{
	unsigned int val;

	if (kstrtouint(buf, 10, &val) || val > 2)
		return -EINVAL;
	mutex_lock(&nabu_lock);
	gm_video_profile = val;
	if (cur_mode == NABU_MODE_VIDEO)
		nabu_apply_state_hw(NABU_MODE_VIDEO);
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t ddr_floor_show(struct kobject *k, struct kobj_attribute *a, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%u\n", gm_ddr_floor);
}

static ssize_t ddr_floor_store(struct kobject *k, struct kobj_attribute *a,
			       const char *buf, size_t count)
{
	unsigned int val;

	if (kstrtouint(buf, 10, &val) || val > 7980)
		return -EINVAL;
	mutex_lock(&nabu_lock);
	gm_ddr_floor = val;
	nabu_apply_devfreq_for_mode(cur_mode);
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t game_adrenoboost_show(struct kobject *k, struct kobj_attribute *a, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%u\n", gm_game_adrenoboost);
}

static ssize_t game_adrenoboost_store(struct kobject *k, struct kobj_attribute *a,
				      const char *buf, size_t count)
{
	unsigned int val;

	if (kstrtouint(buf, 10, &val) || val > 3)
		return -EINVAL;
	mutex_lock(&nabu_lock);
	gm_game_adrenoboost = val;
	if (cur_mode == NABU_MODE_GAME)
		nabu_set_adrenoboost(gm_game_adrenoboost);
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t mode_delay_sec_show(struct kobject *k, struct kobj_attribute *a, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%u\n", gm_mode_delay_sec);
}

static ssize_t mode_delay_sec_store(struct kobject *k, struct kobj_attribute *a,
				    const char *buf, size_t count)
{
	unsigned int val;

	if (kstrtouint(buf, 10, &val) || val > 60)
		return -EINVAL;
	mutex_lock(&nabu_lock);
	WRITE_ONCE(gm_mode_delay_sec, val);
	pending_active = false;
	boost_calm_active = false;
	if (READ_ONCE(screen_on))
		mod_delayed_work(system_unbound_wq, &nabu_poll_work,
				 msecs_to_jiffies(100));
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t max_board_temp_mc_show(struct kobject *k, struct kobj_attribute *a, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%d\n", gm_max_board_temp_mc);
}

static ssize_t max_board_temp_mc_store(struct kobject *k, struct kobj_attribute *a,
				       const char *buf, size_t count)
{
	int val;

	if (kstrtoint(buf, 10, &val) || val < 38000 || val > 56000)
		return -EINVAL;
	mutex_lock(&nabu_lock);
	gm_max_board_temp_mc = val;
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t game_list_show(struct kobject *k, struct kobj_attribute *a, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%s\n", gm_game_list);
}

static ssize_t game_list_store(struct kobject *k, struct kobj_attribute *a,
			       const char *buf, size_t count)
{
	size_t len = min_t(size_t, count, NABU_LIST_LEN - 1);

	mutex_lock(&nabu_lock);
	memcpy(gm_game_list, buf, len);
	gm_game_list[len] = '\0';
	while (len > 0 && (gm_game_list[len - 1] == '\n' || gm_game_list[len - 1] == '\r'))
		gm_game_list[--len] = '\0';
	if (gm_enabled && screen_on)
		queue_delayed_work(system_unbound_wq, &nabu_poll_work, msecs_to_jiffies(150));
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t video_list_show(struct kobject *k, struct kobj_attribute *a, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%s\n", gm_video_list);
}

static ssize_t video_list_store(struct kobject *k, struct kobj_attribute *a,
				const char *buf, size_t count)
{
	size_t len = min_t(size_t, count, NABU_LIST_LEN - 1);

	mutex_lock(&nabu_lock);
	memcpy(gm_video_list, buf, len);
	gm_video_list[len] = '\0';
	while (len > 0 && (gm_video_list[len - 1] == '\n' || gm_video_list[len - 1] == '\r'))
		gm_video_list[--len] = '\0';
	if (gm_enabled && screen_on)
		queue_delayed_work(system_unbound_wq, &nabu_poll_work, msecs_to_jiffies(150));
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t reclaim_now_store(struct kobject *k, struct kobj_attribute *a,
				 const char *buf, size_t count)
{
	int n;

	mutex_lock(&nabu_lock);
	n = nabu_reclaim_background_apps(active_pid);
	pr_info("nabu_super: manual ZSTD background reclaim completed (%d procs)\n", n);
	mutex_unlock(&nabu_lock);
	return count;
}

static struct kobj_attribute version_attr = __ATTR_RO(version);
static struct kobj_attribute status_attr = __ATTR_RO(status);
static struct kobj_attribute video_profile_attr = __ATTR_RW(video_profile);
static struct kobj_attribute ddr_floor_attr = __ATTR_RW(ddr_floor);
static struct kobj_attribute game_adrenoboost_attr = __ATTR_RW(game_adrenoboost);
static struct kobj_attribute mode_delay_sec_attr = __ATTR_RW(mode_delay_sec);
static struct kobj_attribute max_board_temp_mc_attr = __ATTR_RW(max_board_temp_mc);
static struct kobj_attribute game_list_attr = __ATTR_RW(game_list);
static struct kobj_attribute video_list_attr = __ATTR_RW(video_list);
static struct kobj_attribute reclaim_now_attr = __ATTR_WO(reclaim_now);

static struct attribute *nabu_attrs[] = {
	&version_attr.attr,
	&status_attr.attr,
	&enabled_attr.attr,
	&auto_detect_engines_attr.attr,
	&core_isolation_attr.attr,
	&top_boost_attr.attr,
	&bg_reclaim_attr.attr,
	&adaptive_boost_attr.attr,
	&deep_sleep_attr.attr,
	&video_force_attr.attr,
	&video_profile_attr.attr,
	&ddr_floor_attr.attr,
	&game_adrenoboost_attr.attr,
	&mode_delay_sec_attr.attr,
	&max_board_temp_mc_attr.attr,
	&game_list_attr.attr,
	&video_list_attr.attr,
	&reclaim_now_attr.attr,
	NULL,
};

static const struct attribute_group nabu_attr_group = {
	.attrs = nabu_attrs,
};

static int __init nabu_super_init(void)
{
	int ret;

	nabu_kobj = kobject_create_and_add("nabu_super", kernel_kobj);
	if (!nabu_kobj)
		return -ENOMEM;

	ret = sysfs_create_group(nabu_kobj, &nabu_attr_group);
	if (ret) {
		kobject_put(nabu_kobj);
		return ret;
	}

	last_touch_jiffies = jiffies - msecs_to_jiffies(60000);
	screen_off_jiffies = jiffies;

	cpufreq_register_notifier(&nabu_cpufreq_nb, CPUFREQ_POLICY_NOTIFIER);
	msm_drm_register_client(&nabu_drm_nb);
	if (input_register_handler(&nabu_input_handler))
		pr_warn("nabu_super: failed to register touch input handler\n");

	INIT_DELAYED_WORK(&nabu_poll_work, nabu_poll_fn);
	INIT_DELAYED_WORK(&nabu_boot_work, nabu_boot_enforce_fn);

	queue_delayed_work(system_unbound_wq, &nabu_boot_work,
			   msecs_to_jiffies(15000));

	pr_info("nabu_super: NabuSuper v3.0 4-state adaptive engine initialized\n");
	return 0;
}
late_initcall(nabu_super_init);

MODULE_LICENSE("GPL v2");
MODULE_DESCRIPTION("NabuSuper v3.0 4-State Adaptive Power & Game Engine for Xiaomi Pad 5 (nabu)");
