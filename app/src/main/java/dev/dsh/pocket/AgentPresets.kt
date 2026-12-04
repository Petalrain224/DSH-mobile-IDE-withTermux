package dev.dsh.pocket

import org.json.JSONObject

/**
 * A user-facing behaviour preset. These are intentionally prompt presets, not
 * the DSH Web UI's tool-combination presets: the SDK protocol exposes a system
 * prompt but no public agent-preset registry RPC. The UI labels this clearly so
 * users do not mistake it for the official preset system.
 */
data class AgentPreset(
    val id: String,
    val name: String,
    val description: String,
    val prompt: String,
    val builtIn: Boolean,
) {
    fun json(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("prompt", prompt)

    companion object {
        fun from(value: JSONObject): AgentPreset = AgentPreset(
            id = value.string("id", "custom"),
            name = value.string("name", "自定义"),
            description = value.string("description", ""),
            prompt = value.string("prompt", ""),
            builtIn = value.optBoolean("builtIn", false),
        )
    }
}

object AgentPresets {
    fun builtIns(): List<AgentPreset> = listOf(
        AgentPreset(
            id = "standard", name = tr("标准模式"),
            description = tr("使用 DSH 默认行为与完整工具权限"),
            prompt = "", builtIn = true,
        ),
        AgentPreset(
            id = "minimal", name = tr("极简模式"),
            description = tr("回答直接、少解释，优先完成用户任务"),
            prompt = "Be concise. Prefer the smallest correct change, keep explanations short, and report results directly.",
            builtIn = true,
        ),
        AgentPreset(
            id = "creative", name = tr("创造模式"),
            description = tr("鼓励探索替代方案，但保持工程修改可控"),
            prompt = "Be inventive and consider alternative approaches, while keeping changes focused and reversible. Explain important trade-offs briefly.",
            builtIn = true,
        ),
        AgentPreset(
            id = "ptc", name = tr("PTC 模式"),
            description = tr("先计划、再实现、最后验证的工作方式"),
            prompt = "Work in a Plan-Then-Check rhythm: first inspect and plan, then implement, then verify with commands or tests. Report failures honestly.",
            builtIn = true,
        ),
    )
}
