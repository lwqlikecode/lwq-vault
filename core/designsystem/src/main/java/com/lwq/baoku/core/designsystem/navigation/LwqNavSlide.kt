package com.lwq.baoku.core.designsystem.navigation

/**
 * NavHost 过渡的方向语义。
 *
 * [Forward]：新页从右侧进入，旧页向左退出。
 * [Back]：新页从左侧进入，旧页向右退出。
 */
enum class LwqNavSlide {
    /** 新页从右侧进入，旧页向左退出。 */
    Forward,

    /** 新页从左侧进入，旧页向右退出。 */
    Back,
}

/** +1 表示向前，-1 表示返回；四条 transition 共用这一个符号。 */
val LwqNavSlide.sign: Int
    get() = when (this) {
        LwqNavSlide.Forward -> 1
        LwqNavSlide.Back -> -1
    }

/**
 * 由这次导航两端的 route 决定过渡方向。
 *
 * 这个函数**不看**「最后一次点击的是哪个 tab」，只看两端 route 与一级页的有序表：布尔标志
 * 无法描述 push/pop，也会让跳过中间项的 tab 切换拿到同一个符号，两页朝同一方向滑动；而
 * `popUpTo(start)` + `restoreState` 会把栈折叠到起始目的地，点击时的方向标志在 pop 侧本就
 * 不成立。
 *
 * 判定顺序（`tabRoutes` 非空且两端 route 都已知时）：
 *
 * 1. **两端都是一级页** —— 按 [tabRoutes] 的顺序比较，目标排在来源之前算返回，否则前进
 *    （同一项重复点击是前进，不是返回）。
 * 2. **来源是一级页、目标不是** —— 进入二级页，前进。
 * 3. **目标是二级页的来源不明 / 来源是二级页、目标是一级页** —— 回到一级页，返回。
 * 4. **两端都是二级页** —— 按 route 的层级（[depthOf]）比较：目标层级不低于来源算前进，
 *    更浅算返回。同深度（如 `settings/theme` → `settings/theme`、两个互不相干的
 *    `unknown/one` → `unknown/two`）一律前进，宁可让页面从右滑入也不要莫名其妙地"倒退"。
 *
 * 这条层级规则修的是只按「目标是否一级页」判定的老漏洞：`toolbox/calendar/day/{date}`
 * （深度 4）→ `toolbox/calendar`（深度 2）两端都不是一级页，旧实现把目标判成 Forward，
 * 于是从工具内页退回工具页时页面从右侧滑入，方向证反。
 *
 * @param fromRoute 旧页 route；首帧没有来源时为 null。
 * @param toRoute 新页 route；没有目标信息时为 null。
 * @param tabRoutes 一级页 route 的**有序列表**，顺序即底栏/Rail 从左到右的顺序。二级页的
 *   route 模式（如 `tasks/detail/{taskId}`）永远不在其中。传空表是明确的降级：没有任何
 *   route 能被认成一级页，一律前进，且**不**退化成深度比较。
 * @return [LwqNavSlide.Forward] 表示向前，[LwqNavSlide.Back] 表示返回。
 */
fun lwqNavSlide(fromRoute: String?, toRoute: String?, tabRoutes: List<String>): LwqNavSlide {
    // 缺任一端信息、或一级页表为空：给最无害的默认，不从左侧滑入。
    if (toRoute == null || fromRoute == null || tabRoutes.isEmpty()) return LwqNavSlide.Forward
    val fromIsTab = fromRoute in tabRoutes
    val toIsTab = toRoute in tabRoutes
    return when {
        // 两端都是一级页：按底栏顺序比较；同级点击不是返回。
        fromIsTab && toIsTab ->
            if (tabRoutes.indexOf(toRoute) < tabRoutes.indexOf(fromRoute)) LwqNavSlide.Back else LwqNavSlide.Forward
        // 一级页 -> 二级页：进入详情，前进。
        fromIsTab -> LwqNavSlide.Forward
        // 二级页 -> 一级页：回到一级页，返回。
        toIsTab -> LwqNavSlide.Back
        // 两个二级页：按层级深浅判断，同深度按前进。
        else -> if (depthOf(toRoute) >= depthOf(fromRoute)) LwqNavSlide.Forward else LwqNavSlide.Back
    }
}

/**
 * route 的层级深度：以 `/` 分段计数，一级页为 1。
 *
 * 直接数分隔符而不拆字符串：route 模式里的 `{taskId}` 之类占位符本身不含 `/`，所以
 * `toolbox/calendar/day/{date}` 稳定算作 4 层。
 */
internal fun depthOf(route: String): Int = route.count { it == '/' } + 1
