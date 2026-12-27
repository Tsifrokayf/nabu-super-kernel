#!/usr/bin/env python3
"""
Apply all NabuSuper v2.0 self-contained in-kernel patches cleanly and idempotently
to both HOS3 (4.14.180) and AOSP (4.14.357) kernel source trees.
"""
import os, re, sys, shutil

SRC = sys.argv[1]
KIND = sys.argv[2]  # "hos3" or "aosp"
TUNE_SRC = sys.argv[3]

def read(rel):
    p = os.path.join(SRC, rel)
    with open(p, "r", encoding="utf-8", errors="ignore") as f:
        return f.read()

def write(rel, data):
    p = os.path.join(SRC, rel)
    with open(p, "w", encoding="utf-8") as f:
        f.write(data)

def patch_once(rel, marker, target, replacement, required=True):
    txt = read(rel)
    if marker in txt:
        print(f"  [skip-already] {rel} ({marker})")
        return
    if target not in txt:
        msg = f"  [WARN-miss] {rel}: target not found for {marker}"
        if required:
            raise RuntimeError(msg)
        print(msg)
        return
    txt = txt.replace(target, replacement, 1)
    write(rel, txt)
    print(f"  [patched] {rel} ({marker})")

print(f"=== Patching {KIND} at {SRC} ===")

# 1. Install drivers/misc/nabu_super_tune.c + Makefile hook
shutil.copyfile(TUNE_SRC, os.path.join(SRC, "drivers/misc/nabu_super_tune.c"))
mk = read("drivers/misc/Makefile")
if "nabu_super_tune.o" not in mk:
    write("drivers/misc/Makefile", mk + "\nobj-y += nabu_super_tune.o\n")
    print("  [added] drivers/misc/nabu_super_tune.o")
else:
    print("  [skip-already] drivers/misc/Makefile (nabu_super_tune.o)")

# 2. drivers/devfreq/devfreq.c -> export nabu_devfreq_set_floor()
df_helper = """
/* NabuSuper v2.0: safe in-kernel devfreq floor/ceiling helper */
int nabu_devfreq_set_floor(const char *substr,
			   unsigned long min_f, unsigned long max_f)
{
	struct devfreq *df;
	int found = 0;

	if (!substr)
		return -EINVAL;

	mutex_lock(&devfreq_list_lock);
	list_for_each_entry(df, &devfreq_list, node) {
		if (!df || !strstr(dev_name(&df->dev), substr))
			continue;
		mutex_lock(&df->lock);
		if (max_f)
			df->max_freq = max_f;
		df->min_freq = (df->max_freq && min_f > df->max_freq) ? df->max_freq : min_f;
		update_devfreq(df);
		mutex_unlock(&df->lock);
		found++;
	}
	mutex_unlock(&devfreq_list_lock);
	return found ? 0 : -ENODEV;
}
EXPORT_SYMBOL_GPL(nabu_devfreq_set_floor);
"""
df_txt = read("drivers/devfreq/devfreq.c")
if "nabu_devfreq_set_floor" not in df_txt:
    anchor = "MODULE_LICENSE(\"GPL\");"
    if anchor in df_txt:
        df_txt = df_txt.replace(anchor, df_helper + "\n" + anchor, 1)
    else:
        df_txt = df_txt + "\n" + df_helper
    write("drivers/devfreq/devfreq.c", df_txt)
    print("  [patched] drivers/devfreq/devfreq.c (nabu_devfreq_set_floor)")
else:
    print("  [skip-already] drivers/devfreq/devfreq.c")

# 3. fs/proc/task_mmu.c -> export nabu_reclaim_task_anon()
tm_txt = read("fs/proc/task_mmu.c")
if "nabu_reclaim_task_anon" not in tm_txt:
    if "struct reclaim_param reclaim_task_anon(" in tm_txt:
        wrapper = """
/* NabuSuper v2.0: exported background ZSTD anon reclaim helper */
int nabu_reclaim_task_anon(struct task_struct *task)
{
	if (!task)
		return -EINVAL;
	reclaim_task_anon(task, INT_MAX);
	return 0;
}
EXPORT_SYMBOL_GPL(nabu_reclaim_task_anon);
"""
        anchor = "static ssize_t reclaim_write("
        assert anchor in tm_txt, "reclaim_write not found in HOS3 task_mmu.c"
        tm_txt = tm_txt.replace(anchor, wrapper + "\n" + anchor, 1)
        write("fs/proc/task_mmu.c", tm_txt)
        print("  [patched] fs/proc/task_mmu.c (nabu_reclaim_task_anon via reclaim_task_anon)")
    else:
        # AOSP 4.14.357 style
        wrapper = """
/* NabuSuper v2.0: exported background ZSTD anon reclaim helper */
int nabu_reclaim_task_anon(struct task_struct *task)
{
	struct mm_struct *mm;
	struct vm_area_struct *vma;

	if (!task)
		return -EINVAL;
	mm = get_task_mm(task);
	if (!mm)
		return 0;
	{
		struct mm_walk reclaim_walk = {
			.pmd_entry = reclaim_pte_range,
			.mm = mm,
		};
		down_read(&mm->mmap_sem);
		for (vma = mm->mmap; vma; vma = vma->vm_next) {
			if (is_vm_hugetlb_page(vma))
				continue;
			if (vma->vm_flags & VM_LOCKED)
				continue;
			if (!vma_is_anonymous(vma))
				continue;
			if (get_nr_swap_pages() <= 0 ||
			    get_mm_counter(mm, MM_ANONPAGES) == 0)
				break;
			if (walk_page_range(vma->vm_start, vma->vm_end, &reclaim_walk))
				break;
		}
		flush_tlb_mm(mm);
		up_read(&mm->mmap_sem);
	}
	mmput(mm);
	return 0;
}
EXPORT_SYMBOL_GPL(nabu_reclaim_task_anon);
"""
        anchor = "static ssize_t reclaim_write("
        assert anchor in tm_txt, "reclaim_write not found in AOSP task_mmu.c"
        tm_txt = tm_txt.replace(anchor, wrapper + "\n" + anchor, 1)
        write("fs/proc/task_mmu.c", tm_txt)
        print("  [patched] fs/proc/task_mmu.c (nabu_reclaim_task_anon AOSP)")
else:
    print("  [skip-already] fs/proc/task_mmu.c")

# 4. drivers/gpu/msm/adreno.c -> Built-in GPU 692 MHz OC + 150 MHz Idle + -1 UV OPP injector
ad_txt = read("drivers/gpu/msm/adreno.c")
if "NabuSuper v2.0: built-in Adreno 640 692 MHz OC" not in ad_txt:
    # Add #include <linux/pm_opp.h> if missing (already included via dev_pm_opp_of_add_table)
    target = """\t\tif (of_property_read_u32(child, "qcom,bus-max",
\t\t\t&level->bus_max))
\t\t\tlevel->bus_max = level->bus_freq;
\t}

\treturn 0;"""
    oc_block = """\t\tif (of_property_read_u32(child, "qcom,bus-max",
\t\t\t&level->bus_max))
\t\t\tlevel->bus_max = level->bus_freq;
\t}

\t/* NabuSuper v2.0: built-in Adreno 640 692 MHz OC + 150 MHz idle + -1 UV OPP
\t * Automatically upgrades stock unpatched vendor_boot DTB (<=675 MHz) to verified
\t * 692 MHz (TURBO_L1 0x141) and 150 MHz idle (LOW_SVS 0x30). Leaves already-patched
\t * 692 MHz DTBs untouched. */
\tif (pwr->num_pwrlevels >= 5 && pwr->pwrlevels[0].gpu_freq > 0 &&
\t    pwr->pwrlevels[0].gpu_freq < 692000000) {
\t\tint last = pwr->num_pwrlevels - 1;
\t\tbool has_zero = (pwr->pwrlevels[last].gpu_freq == 0);
\t\tint active_n = has_zero ? last : pwr->num_pwrlevels;

\t\tdev_pm_opp_add(&device->pdev->dev, 692000000UL, 0x141UL);
\t\tdev_pm_opp_add(&device->pdev->dev, 150000000UL, 0x30UL);

\t\tif (pwr->num_pwrlevels + 1 <= KGSL_MAX_PWRLEVELS) {
\t\t\tint k;
\t\t\tfor (k = pwr->num_pwrlevels; k > 0; k--)
\t\t\t\tpwr->pwrlevels[k] = pwr->pwrlevels[k - 1];
\t\t\tpwr->pwrlevels[0].gpu_freq = 692000000;
\t\t\tpwr->pwrlevels[0].bus_freq = pwr->pwrlevels[1].bus_freq;
\t\t\tpwr->pwrlevels[0].bus_min = pwr->pwrlevels[1].bus_freq;
\t\t\tpwr->pwrlevels[0].bus_max = pwr->pwrlevels[1].bus_max;
\t\t\tpwr->num_pwrlevels++;
\t\t\tactive_n++;
\t\t} else {
\t\t\tpwr->pwrlevels[0].gpu_freq = 692000000;
\t\t}

\t\tif (pwr->pwrlevels[active_n - 1].gpu_freq > 150000000 &&
\t\t    pwr->num_pwrlevels + 1 <= KGSL_MAX_PWRLEVELS) {
\t\t\tif (has_zero)
\t\t\t\tpwr->pwrlevels[pwr->num_pwrlevels] = pwr->pwrlevels[pwr->num_pwrlevels - 1];
\t\t\tpwr->pwrlevels[active_n].gpu_freq = 150000000;
\t\t\tpwr->pwrlevels[active_n].bus_freq = 2;
\t\t\tpwr->pwrlevels[active_n].bus_min = 1;
\t\t\tpwr->pwrlevels[active_n].bus_max = 3;
\t\t\tpwr->num_pwrlevels++;
\t\t}
\t\tpr_info("nabu_super: injected Adreno 640 692 MHz OC + 150 MHz idle (%u levels)\\n",
\t\t\tpwr->num_pwrlevels);
\t}

\treturn 0;"""
    assert target in ad_txt, f"adreno_of_parse_pwrlevels target not found in {KIND}"
    write("drivers/gpu/msm/adreno.c", ad_txt.replace(target, oc_block, 1))
    print("  [patched] drivers/gpu/msm/adreno.c (692 MHz OC + 150 MHz idle)")
else:
    print("  [skip-already] drivers/gpu/msm/adreno.c")

# 5. drivers/devfreq/governor_msm_adreno_tz.c -> default adrenoboost = 2
tz_txt = read("drivers/devfreq/governor_msm_adreno_tz.c")
if "static unsigned int adrenoboost = 2;" in tz_txt:
    print("  [skip-already] governor_msm_adreno_tz.c (adrenoboost=2)")
elif "static unsigned int adrenoboost = 1;" in tz_txt:
    write("drivers/devfreq/governor_msm_adreno_tz.c",
          tz_txt.replace("static unsigned int adrenoboost = 1;", "static unsigned int adrenoboost = 2;", 1))
    print("  [patched] governor_msm_adreno_tz.c (adrenoboost 1 -> 2)")
elif "static unsigned int adrenoboost = 0;" in tz_txt:
    write("drivers/devfreq/governor_msm_adreno_tz.c",
          tz_txt.replace("static unsigned int adrenoboost = 0;", "static unsigned int adrenoboost = 2;", 1))
    print("  [patched] governor_msm_adreno_tz.c (adrenoboost 0 -> 2)")
else:
    print("  [WARN] adrenoboost not found in governor_msm_adreno_tz.c (checking)")

# 6. drivers/gpu/msm/kgsl_pwrctrl.c -> built-in force_no_nap=1, bus_split=0, idle_timer=150ms
kp_txt = read("drivers/gpu/msm/kgsl_pwrctrl.c")
if "NabuSuper v2.0: KGSL anti-stutter defaults" not in kp_txt:
    target = "\treturn result;\n\nerror_cleanup_pwr_limit:"
    repl = """\t/* NabuSuper v2.0: KGSL anti-stutter defaults (no nap, bus_split=0, 150ms idle) */
\tset_bit(KGSL_PWRFLAGS_NAP_OFF, &pwr->ctrl_flags);
\tpwr->bus_control = false;
\tpwr->interval_timeout = msecs_to_jiffies(150);
\treturn result;

error_cleanup_pwr_limit:"""
    assert target in kp_txt, f"kgsl_pwrctrl_init tail not found in {KIND}"
    write("drivers/gpu/msm/kgsl_pwrctrl.c", kp_txt.replace(target, repl, 1))
    print("  [patched] drivers/gpu/msm/kgsl_pwrctrl.c (no_nap, bus_split=0, idle_timer=150)")
else:
    print("  [skip-already] drivers/gpu/msm/kgsl_pwrctrl.c")

# 7. kernel/sched/cpufreq_schedutil.c -> per-cluster anti-ping-pong defaults
su_txt = read("kernel/sched/cpufreq_schedutil.c")
if "NabuSuper v2.0: anti-ping-pong schedutil" not in su_txt:
    target = """\ttunables->up_rate_limit_us =
\t\t\t\tcpufreq_policy_transition_delay_us(policy);
\ttunables->down_rate_limit_us =
\t\t\t\tcpufreq_policy_transition_delay_us(policy);
\ttunables->hispeed_load = DEFAULT_HISPEED_LOAD;
\ttunables->hispeed_freq = 0;"""
    repl = """\t/* NabuSuper v2.0: anti-ping-pong schedutil frame-hold defaults */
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
    if target in su_txt:
        write("kernel/sched/cpufreq_schedutil.c", su_txt.replace(target, repl, 1))
        print("  [patched] kernel/sched/cpufreq_schedutil.c (anti-ping-pong defaults)")
    else:
        aosp_target = """\ttunables->up_rate_limit_us =
\t\t\t\tcpufreq_policy_transition_delay_us(policy);
\ttunables->down_rate_limit_us =
\t\t\t\tcpufreq_policy_transition_delay_us(policy);"""
        aosp_repl = """\t/* NabuSuper v2.0: anti-ping-pong schedutil frame-hold defaults */
\ttunables->up_rate_limit_us = 500;
\ttunables->down_rate_limit_us = (policy->cpu < 4) ? 25000 : 35000;"""
        assert aosp_target in su_txt, f"schedutil init target not found in {KIND}"
        write("kernel/sched/cpufreq_schedutil.c", su_txt.replace(aosp_target, aosp_repl, 1))
        print("  [patched] kernel/sched/cpufreq_schedutil.c (AOSP anti-ping-pong rate_limit defaults)")
else:
    print("  [skip-already] kernel/sched/cpufreq_schedutil.c")

# 8. kernel/sched/core_ctl.c -> keep 3 Big + 1 Prime online by default
patch_once(
    "kernel/sched/core_ctl.c",
    "NabuSuper v2.0: keep Big/Prime online",
    "\tcluster->min_cpus = 1;",
    "\t/* NabuSuper v2.0: keep Big/Prime online */\n\tcluster->min_cpus = (first_cpu >= 4 && first_cpu < 7) ? 3 : 1;",
    required=False,
)

# 9. kernel/sched/fair.c & kernel/sched/core.c -> WALT boost + sched_lib_name Unity/UE/DXVK
patch_once(
    "kernel/sched/fair.c",
    "sysctl_sched_min_task_util_for_boost = 15;",
    "unsigned int sysctl_sched_min_task_util_for_boost = 51;",
    "unsigned int sysctl_sched_min_task_util_for_boost = 15;",
    required=False,
)
patch_once(
    "kernel/sched/core.c",
    "libil2cpp.so",
    "char sched_lib_name[LIB_PATH_LENGTH];\nunsigned int sched_lib_mask_force;",
    'char sched_lib_name[LIB_PATH_LENGTH] = "libunity.so, libil2cpp.so, libmain.so, libUE4.so, libUE5.so, libdxvk, libfb.so";\nunsigned int sched_lib_mask_force = 240;',
    required=False,
)

# 10. drivers/block/zram/zram_drv.c -> default_compressor = "zstd"
patch_once(
    "drivers/block/zram/zram_drv.c",
    'default_compressor = "zstd"',
    'static const char *default_compressor = "lz4";',
    'static const char *default_compressor = "zstd";',
    required=True,
)

# 11. net/sched/sch_fq_codel.c -> make fq_codel default qdisc from boot!
fq_txt = read("net/sched/sch_fq_codel.c")
if "default_qdisc_ops = &fq_codel_qdisc_ops" not in fq_txt:
    target = """static int __init fq_codel_module_init(void)
{
\treturn register_qdisc(&fq_codel_qdisc_ops);
}"""
    repl = """extern const struct Qdisc_ops *default_qdisc_ops;

static int __init fq_codel_module_init(void)
{
\tint ret = register_qdisc(&fq_codel_qdisc_ops);
\tif (!ret)
\t\tdefault_qdisc_ops = &fq_codel_qdisc_ops;
\treturn ret;
}"""
    assert target in fq_txt, f"fq_codel_module_init not found in {KIND}"
    write("net/sched/sch_fq_codel.c", fq_txt.replace(target, repl, 1))
    print("  [patched] net/sched/sch_fq_codel.c (default qdisc = fq_codel)")
else:
    print("  [skip-already] net/sched/sch_fq_codel.c")

# 12. VM anti-drop defaults (swappiness=80, vfs_cache_pressure=40, page_cluster=0, dirty_ratio=30)
patch_once("mm/vmscan.c", "vm_swappiness = 80;", "int vm_swappiness = 60;", "int vm_swappiness = 80;", required=True)
patch_once("fs/dcache.c", "sysctl_vfs_cache_pressure __read_mostly = 40;", "int sysctl_vfs_cache_pressure __read_mostly = 100;", "int sysctl_vfs_cache_pressure __read_mostly = 40;", required=True)
patch_once("mm/page-writeback.c", "vm_dirty_ratio = 30;", "int vm_dirty_ratio = 20;", "int vm_dirty_ratio = 30;", required=True)
patch_once(
    "mm/swap.c",
    "/* NabuSuper v2.0: ZRAM page_cluster=0 */",
    "\tif (megs < 16)\n\t\tpage_cluster = 2;\n\telse\n\t\tpage_cluster = 3;",
    "\t/* NabuSuper v2.0: ZRAM page_cluster=0 */\n\t(void)megs;\n\tpage_cluster = 0;",
    required=True,
)

# 13. drivers/scsi/ufs/ufshcd.c -> lock UFS 300 MHz (clk_scaling=false), keep hibern8_on_idle=true (5ms) + rpm_lvl=1 for Samsung WriteBooster SLC flush!
ufs_txt = read("drivers/scsi/ufs/ufshcd.c")
if "NabuSuper v2.0: lock UFS max clk" not in ufs_txt:
    target = "\t\t\thba->clk_scaling.is_allowed = true;"
    repl = "\t\t\t/* NabuSuper v2.0: lock UFS max clk (300MHz), keep hibern8 for WriteBooster SLC flush */\n\t\t\thba->clk_scaling.is_allowed = false;"
    if target in ufs_txt:
        write("drivers/scsi/ufs/ufshcd.c", ufs_txt.replace(target, repl, 1))
        print("  [patched] drivers/scsi/ufs/ufshcd.c (UFS 300MHz lock)")
    else:
        print("  [WARN-miss] ufshcd.c clk_scaling.is_allowed = true not found")
else:
    print("  [skip-already] drivers/scsi/ufs/ufshcd.c")

# 14. KernelSU / SUSFS compatibility fixes
if KIND == "hos3":
    patch_once(
        "drivers/kernelsu/include/uapi/supercall.h",
        "KERNEL_SU_UAPI_VERSION = 5;",
        "static const __u32 KERNEL_SU_UAPI_VERSION = 6;",
        "static const __u32 KERNEL_SU_UAPI_VERSION = 5;",
        required=False,
    )
elif KIND == "aosp":
    patch_once(
        "drivers/kernelsu/policy/allowlist.c",
        "default_non_root_profile.umount_modules = false;",
        "default_non_root_profile.umount_modules = true;",
        "default_non_root_profile.umount_modules = false;",
        required=True,
    )
    ns_old = """\tif (susfs_is_current_proc_umounted()) {
\t\thlist_for_each_entry_rcu(p, head, mnt_hash)
\t\t\tif (p->mnt_id < DEFAULT_KSU_MNT_ID && &p->mnt_parent->mnt == mnt && p->mnt_mountpoint == dentry)
\t\t\t\treturn p;
\t}"""
    ns_new = """\tif (susfs_is_current_proc_umounted()) {
\t\thlist_for_each_entry_rcu(p, head, mnt_hash) {
\t\t\tif (&p->mnt_parent->mnt == mnt && p->mnt_mountpoint == dentry) {
\t\t\t\tif (p->mnt_id < DEFAULT_KSU_MNT_ID)
\t\t\t\t\treturn p;
\t\t\t\t/* NabuSuper v2.0: preserve systemless /vendor/lib* GPU driver mounts */
\t\t\t\tif (p->mnt_parent && p->mnt_parent->mnt_id >= DEFAULT_KSU_MNT_ID)
\t\t\t\t\treturn p;
\t\t\t\tif (p->mnt_parent && p->mnt_parent->mnt_mountpoint &&
\t\t\t\t    p->mnt_parent->mnt_mountpoint->d_name.len == 6 &&
\t\t\t\t    !memcmp(p->mnt_parent->mnt_mountpoint->d_name.name, "vendor", 6) &&
\t\t\t\t    ((dentry->d_name.len == 5 && !memcmp(dentry->d_name.name, "lib64", 5)) ||
\t\t\t\t     (dentry->d_name.len == 3 && !memcmp(dentry->d_name.name, "lib", 3))))
\t\t\t\t\treturn p;
\t\t\t}
\t\t}
\t\treturn NULL;
\t}"""
    patch_once("fs/namespace.c", "preserve systemless /vendor/lib*", ns_old, ns_new, required=True)

print(f"=== {KIND} v2.0 patching complete! ===")
