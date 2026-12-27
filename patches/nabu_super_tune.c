// SPDX-License-Identifier: GPL-2.0-only
/*
 * NabuSuper v2.0 Built-in Hardware Tuner & Auto Game Mode Engine
 * Target: Xiaomi Pad 5 (nabu / SM8150-AC) — HyperOS 3 (4.14.180) & AOSP (4.14.357)
 *
 * Self-contained in-kernel driver (zero external modules/daemons required):
 *  - Enforces CPU per-cluster floors + anti-ping-pong schedutil + WALT game tuning
 *  - Enforces LPDDR4X / GPUBW / LLCC / L3 anti-drop devfreq floors
 *  - Auto Game Mode: detects top-app games (by game-engine VMAs or /sys/kernel/nabu_super/game_list)
 *    * Exiles non-game user processes strictly to E-cores (CPU 0-2/0-3)
 *    * Isolates active game threads to Top Cores (CPU 4-7): #1 -> Prime CPU7 (2.96 GHz),
 *      #2 -> Big CPU6 (2.42 GHz), remaining threads -> Big CPU4-5 (2.42 GHz)
 *    * Boosts isolated Top Cores (CPU 4-7) + DDR/GPUBW 7980 with board thermal guard (48 C)
 *    * Compresses idle background apps (oom_score_adj >= 200) into ZSTD ZRAM via reclaim
 *    * Auto-exits and restores full cpusets/schedutil on game exit or screen blank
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

extern int nabu_devfreq_set_floor(const char *substr,
				  unsigned long min_f, unsigned long max_f);
extern int nabu_reclaim_task_anon(struct task_struct *task);
#ifdef CONFIG_SCHED_CORE_CTL
extern int core_ctl_set_boost(bool boost);
#else
static inline int core_ctl_set_boost(bool boost) { return 0; }
#endif

#define NABU_MAX_CANDS		16
#define NABU_MAX_THREADS	128
#define NABU_MAX_BG_PROCS	128
#define NABU_GAME_LIST_LEN	2048
#define NABU_POLL_MS		2500

static DEFINE_MUTEX(nabu_lock);
static struct kobject *nabu_kobj;
static struct delayed_work nabu_poll_work;
static struct delayed_work nabu_boot_work;

/* Tunables exposed in /sys/kernel/nabu_super/ */
static bool gm_enabled = true;
static bool gm_core_isolation = true;
static bool gm_top_boost = true;
static bool gm_bg_reclaim = true;
static unsigned int gm_ddr_floor = 6881;
static int gm_max_board_temp_mc = 48000;
static char gm_game_list[NABU_GAME_LIST_LEN] =
	"org.fouc.pcport,com.tinybuild.restory,com.tellusim.GravityMark";

/* Live runtime state */
static bool screen_on = true;
static bool gm_active;
static bool gm_boost_clamped;
static bool core_boost_held;
static pid_t active_pid;
static char active_pkg[128] = "none";
static pid_t active_top_tid;
static pid_t active_gfx_tid;
static int last_reclaimed_procs;
static int last_board_temp_mc = 35000;
static int repin_ticks;
static int boot_enforce_pass;

/* Thread runtime tracker for accurate heaviest-thread identification */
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

static void nabu_apply_devfreq_floors(bool gaming)
{
	unsigned long ddr_min = gaming ? 7980UL : (unsigned long)gm_ddr_floor;

	nabu_devfreq_set_floor("cpu-llcc-ddr-bw", ddr_min, 7980UL);
	nabu_devfreq_set_floor("gpubw", ddr_min, 7980UL);
	nabu_devfreq_set_floor("cpu-cpu-llcc-bw", 9155UL, 15258UL);
	nabu_devfreq_set_floor("cpu0-cpu-l3-lat", 902400000UL, 1612800000UL);
	nabu_devfreq_set_floor("cpu4-cpu-l3-lat", 1075200000UL, 1612800000UL);
	nabu_devfreq_set_floor("cpu7-cpu-l3-lat", 1075200000UL, 1612800000UL);
	nabu_devfreq_set_floor("cpu0-cpu-llcc-lat", 4577UL, 15258UL);
	nabu_devfreq_set_floor("cpu4-cpu-llcc-lat", 6881UL, 15258UL);
	nabu_devfreq_set_floor("cpu7-cpu-llcc-lat", 6881UL, 15258UL);
}

static int nabu_cpufreq_notifier_cb(struct notifier_block *nb,
				    unsigned long val, void *data)
{
	struct cpufreq_policy *policy = data;
	unsigned int min_f, max_f;

	if (val != CPUFREQ_ADJUST || !policy)
		return NOTIFY_OK;

	if (policy->cpu < 4) {
		min_f = 1036800;
		max_f = 1785600;
	} else if (policy->cpu < 7) {
		min_f = gm_boost_clamped ? 2419200 : 1171200;
		max_f = 2419200;
	} else {
		min_f = gm_boost_clamped ? 2956800 : 1286400;
		max_f = 2956800;
	}

	if (policy->cpuinfo.max_freq < max_f)
		max_f = policy->cpuinfo.max_freq;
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

static bool nabu_matches_game_list(const char *cmd)
{
	const char *p = gm_game_list;
	size_t cmd_len;

	if (!cmd || !cmd[0])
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
		struct task_struct *threads[32];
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

static void nabu_enter_gamemode(struct task_struct *game, const char *pkg)
{
	int bdt;

	active_pid = game->tgid;
	strlcpy(active_pkg, pkg, sizeof(active_pkg));
	gm_active = true;
	repin_ticks = 0;
	prev_rt_cnt = 0;

	/* Unisolate Big/Prime cores (CPU 6 & CPU 7) via Qualcomm core_ctl boost
	 * BEFORE pinning game threads so set_cpus_allowed_ptr(CPU 7) always succeeds. */
	if (gm_core_isolation && !core_boost_held) {
		if (core_ctl_set_boost(true) == 0)
			core_boost_held = true;
		msleep(40);
	}

	if (gm_core_isolation) {
		nabu_steer_other_apps(active_pid, true);
		nabu_pin_game_threads(game);
	}

	bdt = nabu_read_board_temp_mc();
	if (gm_top_boost && bdt < gm_max_board_temp_mc) {
		gm_boost_clamped = true;
		nabu_refresh_cpu_policies();
		nabu_apply_devfreq_floors(true);
	}

	if (gm_bg_reclaim)
		nabu_reclaim_background_apps(active_pid);

	pr_info("nabu_super: GAME MODE ON -> %s (pid=%d, top_tid=%d, gfx_tid=%d, reclaimed=%d, board=%d)\n",
		active_pkg, active_pid, active_top_tid, active_gfx_tid,
		last_reclaimed_procs, bdt);
}

static void nabu_exit_gamemode(void)
{
	if (!gm_active)
		return;

	pr_info("nabu_super: GAME MODE OFF <- %s (pid=%d)\n",
		active_pkg, active_pid);

	gm_active = false;
	active_pid = 0;
	active_top_tid = 0;
	active_gfx_tid = 0;
	strlcpy(active_pkg, "none", sizeof(active_pkg));
	prev_rt_cnt = 0;

	if (gm_boost_clamped) {
		gm_boost_clamped = false;
		nabu_refresh_cpu_policies();
	}
	nabu_apply_devfreq_floors(false);
	nabu_steer_other_apps(0, false);

	if (core_boost_held) {
		core_ctl_set_boost(false);
		core_boost_held = false;
	}
}

static struct task_struct *nabu_find_top_game(char *out_pkg, size_t out_len)
{
	struct task_struct *p;
	struct task_struct *cands[NABU_MAX_CANDS];
	int cnt = 0, i;
	struct task_struct *found = NULL;

	rcu_read_lock();
	for_each_process(p) {
		struct cgroup *cgrp;
		char cname[32];
		uid_t uid;

		if (cnt >= NABU_MAX_CANDS)
			break;
		if ((p->flags & PF_KTHREAD) || (p->flags & PF_EXITING))
			continue;
		uid = from_kuid(&init_user_ns, task_uid(p));
		if (uid < 10000)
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

		p = cands[i];
		len = get_cmdline(p, cmd, sizeof(cmd) - 1);
		if (len <= 0)
			strlcpy(cmd, p->comm, sizeof(cmd));
		else
			cmd[min_t(int, len, sizeof(cmd) - 1)] = '\0';

		if (nabu_is_ignored_pkg(cmd)) {
			put_task_struct(p);
			continue;
		}

		if (!found &&
		    (nabu_matches_game_list(cmd) || nabu_has_game_engine_vma(p))) {
			strlcpy(out_pkg, cmd, out_len);
			found = p; /* transfer ref to caller */
			continue;
		}
		put_task_struct(p);
	}

	return found;
}

static void nabu_poll_fn(struct work_struct *work)
{
	struct task_struct *game = NULL;
	char pkg[128] = { 0 };

	mutex_lock(&nabu_lock);

	if (!gm_enabled || !screen_on) {
		nabu_exit_gamemode();
		mutex_unlock(&nabu_lock);
		return;
	}

	game = nabu_find_top_game(pkg, sizeof(pkg));

	if (game) {
		if (!gm_active || game->tgid != active_pid) {
			if (gm_active)
				nabu_exit_gamemode();
			nabu_enter_gamemode(game, pkg);
		} else {
			int bdt = nabu_read_board_temp_mc();

			/* Thermal safety guard */
			if (gm_boost_clamped && bdt >= gm_max_board_temp_mc) {
				gm_boost_clamped = false;
				nabu_refresh_cpu_policies();
				pr_info("nabu_super: thermal guard (%d mC), dropping top boost\n", bdt);
			} else if (!gm_boost_clamped && gm_top_boost &&
				   bdt <= gm_max_board_temp_mc - 3000) {
				gm_boost_clamped = true;
				nabu_refresh_cpu_policies();
			}

			/* Re-pin every ~7.5s (3 ticks) to catch late-spawned render/race threads
			 * and re-enforce DDR 7980 against ROM perf-hal overrides */
			repin_ticks++;
			if (repin_ticks >= 3) {
				if (gm_core_isolation) {
					nabu_pin_game_threads(game);
					nabu_steer_other_apps(active_pid, true);
				}
				if (gm_boost_clamped)
					nabu_apply_devfreq_floors(true);
				repin_ticks = 0;
			}
		}
		put_task_struct(game);
	} else if (gm_active) {
		nabu_exit_gamemode();
	}

	mutex_unlock(&nabu_lock);

	if (gm_enabled && screen_on)
		queue_delayed_work(system_unbound_wq, &nabu_poll_work,
				   msecs_to_jiffies(NABU_POLL_MS));
}

static void nabu_boot_enforce_fn(struct work_struct *work)
{
	mutex_lock(&nabu_lock);
	nabu_refresh_cpu_policies();
	nabu_apply_devfreq_floors(gm_active && gm_boost_clamped);
	boot_enforce_pass++;
	pr_info("nabu_super: hardware floors applied (pass=%d, ddr_floor=%u)\n",
		boot_enforce_pass, gm_ddr_floor);
	mutex_unlock(&nabu_lock);

	if (boot_enforce_pass < 2) {
		queue_delayed_work(system_unbound_wq, &nabu_boot_work,
				   msecs_to_jiffies(25000));
	} else if (gm_enabled && screen_on) {
		queue_delayed_work(system_unbound_wq, &nabu_poll_work,
				   msecs_to_jiffies(NABU_POLL_MS));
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
		screen_on = true;
		if (gm_enabled)
			queue_delayed_work(system_unbound_wq, &nabu_poll_work,
					   msecs_to_jiffies(1000));
	} else if (*blank == MSM_DRM_BLANK_POWERDOWN) {
		screen_on = false;
		queue_delayed_work(system_unbound_wq, &nabu_poll_work, 0);
	}
	return 0;
}

static struct notifier_block nabu_drm_nb = {
	.notifier_call = nabu_drm_notifier_cb,
};

/* ---------------- Sysfs Interface (/sys/kernel/nabu_super/) ---------------- */

static ssize_t version_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "NabuSuper-v2.0\n");
}

static ssize_t status_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	int bdt = nabu_read_board_temp_mc();

	return scnprintf(buf, PAGE_SIZE,
		"STATE=%s\nPKG=%s\nPID=%d\nTOP_TID=%d\nGFX_TID=%d\n"
		"BOOST=%d\nISOLATION=%d\nRECLAIMED=%d\nBOARD_MC=%d\nDDR_FLOOR=%u\n",
		gm_active ? "GAME" : "IDLE", active_pkg, active_pid,
		active_top_tid, active_gfx_tid, gm_boost_clamped ? 1 : 0,
		gm_core_isolation ? 1 : 0, last_reclaimed_procs, bdt, gm_ddr_floor);
}

static ssize_t enabled_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%d\n", gm_enabled ? 1 : 0);
}

static ssize_t enabled_store(struct kobject *kobj, struct kobj_attribute *attr,
			     const char *buf, size_t count)
{
	bool val;

	if (kstrtobool(buf, &val))
		return -EINVAL;
	mutex_lock(&nabu_lock);
	gm_enabled = val;
	if (!gm_enabled)
		nabu_exit_gamemode();
	else if (screen_on)
		queue_delayed_work(system_unbound_wq, &nabu_poll_work,
				   msecs_to_jiffies(500));
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t core_isolation_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%d\n", gm_core_isolation ? 1 : 0);
}

static ssize_t core_isolation_store(struct kobject *kobj, struct kobj_attribute *attr,
				    const char *buf, size_t count)
{
	bool val;

	if (kstrtobool(buf, &val))
		return -EINVAL;
	mutex_lock(&nabu_lock);
	gm_core_isolation = val;
	if (!gm_core_isolation && gm_active)
		nabu_steer_other_apps(0, false);
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t top_boost_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%d\n", gm_top_boost ? 1 : 0);
}

static ssize_t top_boost_store(struct kobject *kobj, struct kobj_attribute *attr,
			       const char *buf, size_t count)
{
	bool val;

	if (kstrtobool(buf, &val))
		return -EINVAL;
	mutex_lock(&nabu_lock);
	gm_top_boost = val;
	if (!gm_top_boost && gm_boost_clamped) {
		gm_boost_clamped = false;
		nabu_refresh_cpu_policies();
		nabu_apply_devfreq_floors(false);
	}
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t bg_reclaim_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%d\n", gm_bg_reclaim ? 1 : 0);
}

static ssize_t bg_reclaim_store(struct kobject *kobj, struct kobj_attribute *attr,
				const char *buf, size_t count)
{
	bool val;

	if (kstrtobool(buf, &val))
		return -EINVAL;
	gm_bg_reclaim = val;
	return count;
}

static ssize_t reclaim_now_store(struct kobject *kobj, struct kobj_attribute *attr,
				 const char *buf, size_t count)
{
	mutex_lock(&nabu_lock);
	nabu_reclaim_background_apps(active_pid);
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t ddr_floor_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%u\n", gm_ddr_floor);
}

static ssize_t ddr_floor_store(struct kobject *kobj, struct kobj_attribute *attr,
			       const char *buf, size_t count)
{
	unsigned int val;

	if (kstrtouint(buf, 10, &val) || val > 7980)
		return -EINVAL;
	mutex_lock(&nabu_lock);
	gm_ddr_floor = val;
	nabu_apply_devfreq_floors(gm_active && gm_boost_clamped);
	mutex_unlock(&nabu_lock);
	return count;
}

static ssize_t max_board_temp_mc_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%d\n", gm_max_board_temp_mc);
}

static ssize_t max_board_temp_mc_store(struct kobject *kobj, struct kobj_attribute *attr,
				       const char *buf, size_t count)
{
	int val;

	if (kstrtoint(buf, 10, &val) || val < 38000 || val > 56000)
		return -EINVAL;
	gm_max_board_temp_mc = val;
	return count;
}

static ssize_t game_list_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf)
{
	return scnprintf(buf, PAGE_SIZE, "%s\n", gm_game_list);
}

static ssize_t game_list_store(struct kobject *kobj, struct kobj_attribute *attr,
			       const char *buf, size_t count)
{
	size_t n = min_t(size_t, count, sizeof(gm_game_list) - 1);

	mutex_lock(&nabu_lock);
	memcpy(gm_game_list, buf, n);
	gm_game_list[n] = '\0';
	strim(gm_game_list);
	mutex_unlock(&nabu_lock);
	return count;
}

static struct kobj_attribute attr_version = __ATTR_RO(version);
static struct kobj_attribute attr_status = __ATTR_RO(status);
static struct kobj_attribute attr_enabled = __ATTR_RW(enabled);
static struct kobj_attribute attr_core_isolation = __ATTR_RW(core_isolation);
static struct kobj_attribute attr_top_boost = __ATTR_RW(top_boost);
static struct kobj_attribute attr_bg_reclaim = __ATTR_RW(bg_reclaim);
static struct kobj_attribute attr_reclaim_now = __ATTR_WO(reclaim_now);
static struct kobj_attribute attr_ddr_floor = __ATTR_RW(ddr_floor);
static struct kobj_attribute attr_max_board_temp_mc = __ATTR_RW(max_board_temp_mc);
static struct kobj_attribute attr_game_list = __ATTR_RW(game_list);

static struct attribute *nabu_super_attrs[] = {
	&attr_version.attr,
	&attr_status.attr,
	&attr_enabled.attr,
	&attr_core_isolation.attr,
	&attr_top_boost.attr,
	&attr_bg_reclaim.attr,
	&attr_reclaim_now.attr,
	&attr_ddr_floor.attr,
	&attr_max_board_temp_mc.attr,
	&attr_game_list.attr,
	NULL,
};

static const struct attribute_group nabu_super_attr_group = {
	.attrs = nabu_super_attrs,
};

static int __init nabu_super_tune_init(void)
{
	int ret;

	nabu_kobj = kobject_create_and_add("nabu_super", kernel_kobj);
	if (!nabu_kobj)
		return -ENOMEM;

	ret = sysfs_create_group(nabu_kobj, &nabu_super_attr_group);
	if (ret) {
		kobject_put(nabu_kobj);
		return ret;
	}

	cpufreq_register_notifier(&nabu_cpufreq_nb, CPUFREQ_POLICY_NOTIFIER);
	msm_drm_register_client(&nabu_drm_nb);

	INIT_DELAYED_WORK(&nabu_poll_work, nabu_poll_fn);
	INIT_DELAYED_WORK(&nabu_boot_work, nabu_boot_enforce_fn);

	/* Apply hardware floors at t=20s and t=45s after ROM post_boot scripts */
	queue_delayed_work(system_unbound_wq, &nabu_boot_work,
			   msecs_to_jiffies(20000));

	pr_info("nabu_super: NabuSuper v2.0 built-in tuner & auto Game Mode initialized\n");
	return 0;
}
late_initcall(nabu_super_tune_init);
