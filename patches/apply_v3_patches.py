#!/usr/bin/env python3
"""
Upgrade both HOS3 (4.14.180) and AOSP (4.14.357) kernel source trees cleanly to NabuSuper v3.0:
  - Installs v3.0 4-state adaptive power/performance engine (drivers/misc/nabu_super_tune.c)
  - Exports nabu_core_ctl_set_limits() in kernel/sched/core_ctl.c (and sets eco default min_cpus=0)
  - Exports nabu_kgsl_set_profile() & nabu_kgsl_get_load() in drivers/gpu/msm/kgsl_pwrctrl.c
    (and removes permanent no_nap at boot so GPU naps outside GAME!)
  - Exports nabu_set_adrenoboost() in drivers/devfreq/governor_msm_adreno_tz.c (default=0 outside GAME)
  - Switches schedutil boot defaults to balanced eco (hispeed_load=85, down_rate_limit=10ms)
  - Re-enables UFS clk_scaling so UFS idles cleanly outside load (scales to 300MHz on demand)
"""
import os, sys, shutil

SRC = sys.argv[1]
KIND = sys.argv[2]  # "hos3" or "aosp"
TUNE_SRC = sys.argv[3]

def read(rel):
    with open(os.path.join(SRC, rel), "r", encoding="utf-8", errors="ignore") as f:
        return f.read()

def write(rel, data):
    with open(os.path.join(SRC, rel), "w", encoding="utf-8") as f:
        f.write(data)

print(f"=== Upgrading {KIND} at {SRC} to NabuSuper v3.0 ===")

# 1. Install v3.0 nabu_super_tune.c
shutil.copyfile(TUNE_SRC, os.path.join(SRC, "drivers/misc/nabu_super_tune.c"))
print("  [installed] drivers/misc/nabu_super_tune.c (v3.0)")

# 2. drivers/devfreq/governor_msm_adreno_tz.c -> default adrenoboost=0 + export nabu_set_adrenoboost()
tz = read("drivers/devfreq/governor_msm_adreno_tz.c")
if "static unsigned int adrenoboost = 2;" in tz:
    tz = tz.replace("static unsigned int adrenoboost = 2;", "static unsigned int adrenoboost = 0;", 1)
elif "static unsigned int adrenoboost = 1;" in tz:
    tz = tz.replace("static unsigned int adrenoboost = 1;", "static unsigned int adrenoboost = 0;", 1)

if "nabu_set_adrenoboost(" not in tz:
    helper = """
void nabu_set_adrenoboost(unsigned int level)
{
\tadrenoboost = (level > 3) ? 3 : level;
}
EXPORT_SYMBOL_GPL(nabu_set_adrenoboost);
"""
    anchor = "static DEVICE_ATTR(adrenoboost,"
    assert anchor in tz, f"adrenoboost DEVICE_ATTR not found in {KIND}"
    tz = tz.replace(anchor, helper + "\n" + anchor, 1)
    print("  [patched] governor_msm_adreno_tz.c (adrenoboost=0 + nabu_set_adrenoboost)")
else:
    print("  [skip-already] governor_msm_adreno_tz.c")
write("drivers/devfreq/governor_msm_adreno_tz.c", tz)

# 3. drivers/gpu/msm/kgsl_pwrctrl.c -> save device ptr, remove permanent NAP_OFF at boot, export helpers
kp = read("drivers/gpu/msm/kgsl_pwrctrl.c")
v2_block = """\t/* NabuSuper v2.0: KGSL anti-stutter defaults (no nap, bus_split=0, 150ms idle) */
\tset_bit(KGSL_PWRFLAGS_NAP_OFF, &pwr->ctrl_flags);
\tpwr->bus_control = false;
\tpwr->interval_timeout = msecs_to_jiffies(150);"""
v3_block = """\t/* NabuSuper v3.0: eco KGSL boot defaults (nap ON, bus_split=1, 64ms idle);
\t * GAME mode raises no_nap/idle_timer dynamically via nabu_kgsl_set_profile(). */
\tnabu_kgsl_dev = device;
\tclear_bit(KGSL_PWRFLAGS_NAP_OFF, &pwr->ctrl_flags);
\tpwr->bus_control = true;
\tpwr->interval_timeout = msecs_to_jiffies(64);"""

if v2_block in kp:
    kp = kp.replace(v2_block, v3_block, 1)
    print("  [updated] kgsl_pwrctrl.c (eco nap ON boot defaults + nabu_kgsl_dev)")
elif "nabu_kgsl_dev = device;" not in kp:
    target = "\treturn result;\n\nerror_cleanup_pwr_limit:"
    assert target in kp, f"kgsl_pwrctrl_init tail not found in {KIND}"
    kp = kp.replace(target, v3_block + "\n" + target, 1)
    print("  [patched] kgsl_pwrctrl.c (eco defaults + nabu_kgsl_dev)")

if "static struct kgsl_device *nabu_kgsl_dev;" not in kp:
    decl_anchor = "#include \"kgsl_device.h\""
    assert decl_anchor in kp, f"kgsl_device.h include not found in {KIND}"
    kp = kp.replace(decl_anchor, decl_anchor + "\n\nstatic struct kgsl_device *nabu_kgsl_dev;", 1)

if "void nabu_kgsl_set_profile(" not in kp:
    kgsl_helpers = """
/* NabuSuper v3.0: dynamic in-kernel GPU ceiling, nap & idle profile control */
void nabu_kgsl_set_profile(unsigned int max_hz, bool no_nap, unsigned int idle_ms)
{
\tstruct kgsl_device *device = nabu_kgsl_dev;

\tif (!device)
\t\treturn;
\tkgsl_pwrctrl_max_clock_set(device, max_hz);
\tmutex_lock(&device->mutex);
\t__force_on(device, KGSL_PWRFLAGS_NAP_OFF, no_nap ? 1 : 0);
\tdevice->pwrctrl.bus_control = !no_nap;
\tdevice->pwrctrl.interval_timeout = msecs_to_jiffies(idle_ms ? idle_ms : 64);
\tmutex_unlock(&device->mutex);
}
EXPORT_SYMBOL_GPL(nabu_kgsl_set_profile);

int nabu_kgsl_get_load(void)
{
\tstruct kgsl_device *device = nabu_kgsl_dev;
\tstruct kgsl_clk_stats *stats;
\tu32 busy, total;

\tif (!device)
\t\treturn 0;
\tif (!test_bit(KGSL_PWRFLAGS_AXI_ON, &device->pwrctrl.power_flags))
\t\treturn 0;
\tstats = &device->pwrctrl.clk_stats;
\tbusy = stats->busy_old;
\ttotal = stats->total_old;
\tif (!total)
\t\treturn 0;
\tif (busy > total)
\t\treturn 100;
\treturn (int)((busy * 100U) / total);
}
EXPORT_SYMBOL_GPL(nabu_kgsl_get_load);
"""
    anchor = "static ssize_t kgsl_pwrctrl_force_clk_on_show("
    assert anchor in kp, f"force_clk_on_show anchor not found in {KIND}"
    kp = kp.replace(anchor, kgsl_helpers + "\n" + anchor, 1)
    print("  [exported] kgsl_pwrctrl.c (nabu_kgsl_set_profile + nabu_kgsl_get_load)")
else:
    print("  [skip-already] kgsl_pwrctrl.c helpers")
write("drivers/gpu/msm/kgsl_pwrctrl.c", kp)

# 4. kernel/sched/core_ctl.c -> eco default min_cpus=0 on Big/Prime + export nabu_core_ctl_set_limits()
cc_path = os.path.join(SRC, "kernel/sched/core_ctl.c")
if os.path.isfile(cc_path):
    cc = read("kernel/sched/core_ctl.c")
    old_cc = "\t/* NabuSuper v2.0: keep Big/Prime online */\n\tcluster->min_cpus = (first_cpu >= 4 && first_cpu < 7) ? 3 : 1;"
    new_cc = "\t/* NabuSuper v3.0: eco core_ctl default (let idle Big/Prime cores sleep) */\n\tcluster->min_cpus = (first_cpu >= 4) ? 0 : 1;"
    if old_cc in cc:
        cc = cc.replace(old_cc, new_cc, 1)
        print("  [updated] core_ctl.c (min_cpus=0 for Big/Prime)")
    elif "\tcluster->min_cpus = 1;" in cc and "NabuSuper v3.0: eco core_ctl" not in cc:
        cc = cc.replace("\tcluster->min_cpus = 1;", new_cc, 1)
        print("  [patched] core_ctl.c (min_cpus=0 for Big/Prime)")

    if "int nabu_core_ctl_set_limits(" not in cc:
        cc_helper = """
/* NabuSuper v3.0: safe dynamic per-cluster min/max active core control */
int nabu_core_ctl_set_limits(int first_cpu, unsigned int min_c, unsigned int max_c)
{
\tunsigned int index = 0;
\tstruct cluster_data *cluster = NULL;
\tunsigned long flags;
\tbool found = false;

\tif (unlikely(!initialized))
\t\treturn -ENODEV;

\tspin_lock_irqsave(&state_lock, flags);
\tfor_each_cluster(cluster, index) {
\t\tif (cluster->first_cpu == (unsigned int)first_cpu) {
\t\t\tif (max_c > cluster->num_cpus)
\t\t\t\tmax_c = cluster->num_cpus;
\t\t\tcluster->max_cpus = max_c;
\t\t\tcluster->min_cpus = min(min_c, cluster->max_cpus);
\t\t\tfound = true;
\t\t\tbreak;
\t\t}
\t}
\tspin_unlock_irqrestore(&state_lock, flags);

\tif (found) {
\t\tcpuset_next(cluster);
\t\twake_up_core_ctl_thread(cluster);
\t\treturn 0;
\t}
\treturn -ENODEV;
}
EXPORT_SYMBOL_GPL(nabu_core_ctl_set_limits);
"""
        anchor = "EXPORT_SYMBOL(core_ctl_set_boost);"
        assert anchor in cc, f"core_ctl_set_boost export not found in {KIND}"
        cc = cc.replace(anchor, anchor + "\n" + cc_helper, 1)
        print("  [exported] core_ctl.c (nabu_core_ctl_set_limits)")
    write("kernel/sched/core_ctl.c", cc)

# 5. kernel/sched/cpufreq_schedutil.c -> balanced eco defaults (stop 2.96 GHz spikes on light UI!)
su = read("kernel/sched/cpufreq_schedutil.c")
v2_su_hos3 = """\t/* NabuSuper v2.0: anti-ping-pong schedutil frame-hold defaults */
\ttunables->up_rate_limit_us = 500;
\tif (policy->cpu < 4) {
\t\ttunables->down_rate_limit_us = 25000;
\t\ttunables->hispeed_load = 45;
\t\ttunables->hispeed_freq = 1785600;
\t} else if (policy->cpu < 7) {
\t\ttunables->down_rate_limit_us = 35000;
\t\ttunables->hispeed_load = 35;
\t\ttunables->hispeed_freq = 2419200;
\t} else {
\t\ttunables->down_rate_limit_us = 35000;
\t\ttunables->hispeed_load = 30;
\t\ttunables->hispeed_freq = 2956800;
\t}"""
v3_su_hos3 = """\t/* NabuSuper v3.0: eco-responsive schedutil defaults (GAME mode clamps clocks directly) */
\ttunables->up_rate_limit_us = 1000;
\tif (policy->cpu < 4) {
\t\ttunables->down_rate_limit_us = 10000;
\t\ttunables->hispeed_load = 85;
\t\ttunables->hispeed_freq = 1305600;
\t} else if (policy->cpu < 7) {
\t\ttunables->down_rate_limit_us = 10000;
\t\ttunables->hispeed_load = 85;
\t\ttunables->hispeed_freq = 1497600;
\t} else {
\t\ttunables->down_rate_limit_us = 10000;
\t\ttunables->hispeed_load = 90;
\t\ttunables->hispeed_freq = 1612800;
\t}"""
v2_su_aosp = """\t/* NabuSuper v2.0: anti-ping-pong schedutil frame-hold defaults */
\ttunables->up_rate_limit_us = 500;
\ttunables->down_rate_limit_us = (policy->cpu < 4) ? 25000 : 35000;"""
v3_su_aosp = """\t/* NabuSuper v3.0: eco-responsive schedutil defaults */
\ttunables->up_rate_limit_us = 1000;
\ttunables->down_rate_limit_us = 10000;"""

if v2_su_hos3 in su:
    su = su.replace(v2_su_hos3, v3_su_hos3, 1)
    write("kernel/sched/cpufreq_schedutil.c", su)
    print("  [updated] cpufreq_schedutil.c (HOS3 v3.0 eco defaults)")
elif v2_su_aosp in su:
    su = su.replace(v2_su_aosp, v3_su_aosp, 1)
    write("kernel/sched/cpufreq_schedutil.c", su)
    print("  [updated] cpufreq_schedutil.c (AOSP v3.0 eco defaults)")
else:
    print("  [skip-already] cpufreq_schedutil.c")

# 6. drivers/scsi/ufs/ufshcd.c -> restore on-demand clk_scaling + fix HOS3 missing UFS health descriptor length
ufs = read("drivers/scsi/ufs/ufshcd.c")
v2_ufs = "\t\t\t/* NabuSuper v2.0: lock UFS max clk (300MHz), keep hibern8 for WriteBooster SLC flush */\n\t\t\thba->clk_scaling.is_allowed = false;"
v3_ufs = "\t\t\t/* NabuSuper v3.0: on-demand UFS clk scaling + hibern8 for eco battery & fast burst I/O */\n\t\t\thba->clk_scaling.is_allowed = true;"
if v2_ufs in ufs:
    ufs = ufs.replace(v2_ufs, v3_ufs, 1)
    print("  [updated] ufshcd.c (on-demand UFS clk_scaling=true)")

ufsh = read("drivers/scsi/ufs/ufs.h")
if "QUERY_DESC_HEALTH_DEF_SIZE" not in ufsh:
    old_enum = "\tQUERY_DESC_POWER_DEF_SIZE\t\t= 0x62,\n};"
    new_enum = "\tQUERY_DESC_POWER_DEF_SIZE\t\t= 0x62,\n\tQUERY_DESC_HEALTH_DEF_SIZE\t\t= 0x25,\n};"
    assert old_enum in ufsh, f"QUERY_DESC_POWER_DEF_SIZE not found in {KIND}"
    ufsh = ufsh.replace(old_enum, new_enum, 1)
    write("drivers/scsi/ufs/ufs.h", ufsh)
    print("  [patched] ufs.h (added QUERY_DESC_HEALTH_DEF_SIZE = 0x25)")

if "case QUERY_DESC_IDN_HEALTH:" not in ufs:
    old_map = "\tcase QUERY_DESC_IDN_STRING:\n\t\t*desc_len = QUERY_DESC_MAX_SIZE;\n\t\tbreak;"
    new_map = (old_map +
               "\n\tcase QUERY_DESC_IDN_HEALTH:\n"
               "\t\t*desc_len = hba->desc_size.hlth_desc;\n"
               "\t\tbreak;")
    assert old_map in ufs, f"ufshcd_map_desc_id_to_length anchor not found in {KIND}"
    ufs = ufs.replace(old_map, new_map, 1)
    print("  [patched] ufshcd.c (added QUERY_DESC_IDN_HEALTH length map)")

if "hba->desc_size.hlth_desc = QUERY_DESC_HEALTH_DEF_SIZE;" not in ufs:
    old_init = ("\terr = ufshcd_read_desc_length(hba, QUERY_DESC_IDN_GEOMETRY, 0,\n"
                "\t\t&hba->desc_size.geom_desc);\n"
                "\tif (err)\n"
                "\t\thba->desc_size.geom_desc = QUERY_DESC_GEOMETRY_DEF_SIZE;\n}")
    new_init = ("\terr = ufshcd_read_desc_length(hba, QUERY_DESC_IDN_GEOMETRY, 0,\n"
                "\t\t&hba->desc_size.geom_desc);\n"
                "\tif (err)\n"
                "\t\thba->desc_size.geom_desc = QUERY_DESC_GEOMETRY_DEF_SIZE;\n\n"
                "\terr = ufshcd_read_desc_length(hba, QUERY_DESC_IDN_HEALTH, 0,\n"
                "\t\t&hba->desc_size.hlth_desc);\n"
                "\tif (err)\n"
                "\t\thba->desc_size.hlth_desc = QUERY_DESC_HEALTH_DEF_SIZE;\n}")
    assert old_init in ufs, f"ufshcd_init_desc_sizes anchor not found in {KIND}"
    ufs = ufs.replace(old_init, new_init, 1)

    old_def = "\thba->desc_size.geom_desc = QUERY_DESC_GEOMETRY_DEF_SIZE;\n}"
    new_def = ("\thba->desc_size.geom_desc = QUERY_DESC_GEOMETRY_DEF_SIZE;\n"
               "\thba->desc_size.hlth_desc = QUERY_DESC_HEALTH_DEF_SIZE;\n}")
    assert old_def in ufs, f"ufshcd_def_desc_sizes anchor not found in {KIND}"
    ufs = ufs.replace(old_def, new_def, 1)
    print("  [patched] ufshcd.c (initialized hba->desc_size.hlth_desc for UFS health_descriptor sysfs)")

write("drivers/scsi/ufs/ufshcd.c", ufs)

# 7. kernel/sched/fair.c -> restore balanced WALT min_task_util_for_boost = 45 (prevents light tasks from waking Big cores!)
fair = read("kernel/sched/fair.c")
if "unsigned int sysctl_sched_min_task_util_for_boost = 15;" in fair:
    fair = fair.replace("unsigned int sysctl_sched_min_task_util_for_boost = 15;",
                        "unsigned int sysctl_sched_min_task_util_for_boost = 45;", 1)
    write("kernel/sched/fair.c", fair)
    print("  [updated] kernel/sched/fair.c (WALT min_task_util_for_boost 15 -> 45)")

print(f"=== {KIND} v3.0 upgrade complete! ===")
