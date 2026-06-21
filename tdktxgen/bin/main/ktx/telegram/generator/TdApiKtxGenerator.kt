package ktx.telegram.generator

import java.io.File
import java.io.PrintWriter

data class TLParameter(
    val name: String,
    val type: String,
    val description: String
)

data class TLConstructor(
    val name: String,
    val parameters: List<TLParameter>,
    val parentType: String,
    val description: String
)

data class TLFunction(
    val name: String,
    val parameters: List<TLParameter>,
    val resultType: String,
    val description: String
)

fun main() {
    val tlFile = File("/Users/alexey/StudioProjects/td/td/generate/scheme/td_api.tl")
    if (!tlFile.exists()) {
        println("Error: td_api.tl not found at ${tlFile.absolutePath}")
        return
    }

    val lines = tlFile.readLines()
    var inFunctions = false
    val constructors = mutableListOf<TLConstructor>()
    val functions = mutableListOf<TLFunction>()

    val currentParamDescs = mutableMapOf<String, String>()
    var currentDesc = ""
    var lastParamName = ""

    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        if (trimmed == "---functions---") {
            inFunctions = true
            continue
        }
        if (trimmed.startsWith("//@class")) {
            continue
        }
        if (trimmed.startsWith("//@description")) {
            currentDesc = trimmed.substringAfter("//@description").trim()
            lastParamName = ""
            continue
        }
        if (trimmed.startsWith("//-")) {
            val cont = trimmed.substringAfter("//-").trim()
            if (lastParamName.isNotEmpty()) {
                currentParamDescs[lastParamName] = (currentParamDescs[lastParamName] ?: "") + " " + cont
            } else {
                currentDesc = currentDesc + " " + cont
            }
            continue
        }
        if (trimmed.startsWith("//@")) {
            val content = trimmed.substringAfter("//@")
            val paramName = content.substringBefore(" ").trim()
            val paramDesc = content.substringAfter(" ").trim()
            currentParamDescs[paramName] = paramDesc
            lastParamName = paramName
            continue
        }
        if (trimmed.startsWith("//")) {
            continue
        }
        if (trimmed.endsWith(";")) {
            val def = trimmed.substringBefore(";").trim()
            val left = def.substringBefore("=").trim()
            val right = def.substringAfter("=").trim()
            
            val parentType = right.capitalizeFirst()
            val parts = left.split("\\s+".toRegex())
            val name = parts[0]
            val params = parts.drop(1).map { p ->
                val pName = p.substringBefore(":")
                val pType = p.substringAfter(":")
                TLParameter(pName, pType, currentParamDescs[pName] ?: "")
            }
            
            if (inFunctions) {
                functions.add(TLFunction(name, params, parentType, currentDesc))
            } else {
                constructors.add(TLConstructor(name, params, parentType, currentDesc))
            }
            currentDesc = ""
            currentParamDescs.clear()
            lastParamName = ""
        }
    }

    println("Parsed ${constructors.size} constructors and ${functions.size} functions.")

    val ignoredTypes = setOf("Double", "String", "Int32", "Int53", "Int64", "Bytes", "Bool", "Vector", "Int", "Long", "Boolean", "Vector t", "vector")

    val parentToConstructors = constructors
        .filter { it.parentType !in ignoredTypes }
        .groupBy { it.parentType }

    val multiConstructorParents = parentToConstructors.filter { it.value.size > 1 }.keys

    val outputDir = File("/Users/alexey/StudioProjects/td-ktx/td-core-src/libtd/src/commonMain/kotlin/org/drinkless/tdlib/generated")
    if (!outputDir.exists()) {
        outputDir.mkdirs()
    }

    // 1. Generate TdApi.kt
    val tdApiFile = File(outputDir, "TdApi.kt")
    PrintWriter(tdApiFile).use { pw ->
        pw.println("package org.drinkless.tdlib.generated")
        pw.println()
        pw.println("import kotlinx.serialization.Serializable")
        pw.println("import kotlinx.serialization.SerialName")
        pw.println("import kotlinx.serialization.KSerializer")
        pw.println("import kotlinx.serialization.SerializationException")
        pw.println("import kotlinx.serialization.DeserializationStrategy")
        pw.println("import kotlinx.serialization.encodeToString")
        pw.println("import kotlinx.serialization.decodeFromString")
        pw.println("import kotlinx.serialization.json.Json")
        pw.println("import kotlinx.serialization.json.JsonElement")
        pw.println("import kotlinx.serialization.json.jsonObject")
        pw.println("import kotlinx.serialization.json.jsonPrimitive")
        pw.println("import kotlinx.serialization.json.JsonContentPolymorphicSerializer")
        pw.println()
        pw.println("val tdJson = Json {")
        pw.println("    ignoreUnknownKeys = true")
        pw.println("    encodeDefaults = true")
        pw.println("}")
        pw.println()
        pw.println("interface TdObject")
        pw.println()

        // Generate parent interfaces & polymorphic serializers
        parentToConstructors.filter { it.key in multiConstructorParents }.forEach { (parentName, list) ->
            pw.print(generateParentInterface(parentName, list))
        }

        // Generate concrete data classes for constructors
        constructors.filter { it.parentType !in ignoredTypes }.forEach { c ->
            val isMulti = c.parentType in multiConstructorParents
            val className = if (isMulti) c.name.capitalizeFirst() else c.parentType
            val parentName = if (isMulti) c.parentType else "TdObject"
            pw.print(generateDataClass(className, c.name, c.parameters, parentName, c.description))
        }

        // Generate payload data classes for functions
        functions.forEach { f ->
            val className = f.name.capitalizeFirst()
            pw.print(generateDataClass(className, f.name, f.parameters, "TdObject", f.description))
        }
    }

    // 2. Generate TdKtxClientExtensions.kt
    val extensionsFile = File(outputDir, "TdKtxClientExtensions.kt")
    PrintWriter(extensionsFile).use { pw ->
        pw.println("package org.drinkless.tdlib.generated")
        pw.println()
        pw.println("import org.drinkless.tdlib.TdKtxClient")
        pw.println("import kotlinx.serialization.encodeToString")
        pw.println("import kotlinx.serialization.decodeFromString")
        pw.println()

        functions.forEach { f ->
            pw.print(generateSuspendFunction(f))
        }
    }

    println("Generation finished successfully.")
}

fun String.capitalizeFirst(): String {
    if (this.isEmpty()) return this
    return this[0].uppercaseChar() + this.substring(1)
}

fun snakeToCamel(snake: String): String {
    val parts = snake.split("_")
    return parts[0] + parts.drop(1).joinToString("") { it.capitalizeFirst() }
}

val kotlinKeywords = setOf(
    "class", "interface", "fun", "val", "var", "object", "null", "true", "false",
    "is", "as", "in", "this", "super", "typealias", "typeof", "private",
    "protected", "public", "internal", "package", "import", "return", "throw"
)

fun escapeKeyword(name: String): String {
    return if (name in kotlinKeywords) "`$name`" else name
}

fun mapType(tlType: String): String {
    if (tlType.startsWith("vector<")) {
        val innerType = tlType.substringAfter("vector<").substringBeforeLast(">")
        return "List<${mapType(innerType)}>"
    }
    return when (tlType) {
        "double" -> "Double"
        "string" -> "String"
        "int32" -> "Int"
        "int53" -> "Long"
        "int64" -> "Long"
        "bytes" -> "String"
        "Bool" -> "Boolean"
        else -> tlType.capitalizeFirst()
    }
}

fun isNullableType(tlType: String): Boolean {
    if (tlType == "int32" || tlType == "int53" || tlType == "int64" || tlType == "double" || tlType == "Bool") {
        return false
    }
    return true
}

fun generateParentInterface(
    parentName: String,
    constructors: List<TLConstructor>
): String {
    val sb = StringBuilder()
    sb.append("@Serializable(with = ${parentName}Serializer::class)\n")
    sb.append("sealed interface $parentName : TdObject\n\n")
    
    sb.append("object ${parentName}Serializer : JsonContentPolymorphicSerializer<$parentName>(${parentName}::class) {\n")
    sb.append("    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<$parentName> {\n")
    sb.append("        val type = element.jsonObject[\"@type\"]?.jsonPrimitive?.content\n")
    sb.append("        return when (type) {\n")
    constructors.forEach { c ->
        val childClassName = c.name.capitalizeFirst()
        sb.append("            \"${c.name}\" -> $childClassName.serializer()\n")
    }
    sb.append("            else -> throw SerializationException(\"Unknown type for $parentName: \$type\")\n")
    sb.append("        }\n")
    sb.append("    }\n")
    sb.append("}\n\n")
    
    return sb.toString()
}

fun generateDataClass(
    className: String,
    constructorName: String,
    parameters: List<TLParameter>,
    parentInterface: String?,
    description: String
): String {
    val sb = StringBuilder()
    if (description.isNotEmpty()) {
        sb.append("/**\n")
        sb.append(" * ${description.replace("\n", "\n * ")}\n")
        parameters.forEach { p ->
            if (p.description.isNotEmpty()) {
                sb.append(" * @param ${snakeToCamel(p.name)} ${p.description.replace("\n", " ")}\n")
            }
        }
        sb.append(" */\n")
    }
    sb.append("@Serializable\n")
    
    val extendsBlock = if (parentInterface != null) " : $parentInterface" else " : TdObject"
    
    if (parameters.isEmpty()) {
        sb.append("class $className(\n")
        sb.append("    @SerialName(\"@type\") val tdType: String = \"$constructorName\"\n")
        sb.append(")$extendsBlock\n\n")
    } else {
        sb.append("data class $className(\n")
        parameters.forEach { p ->
            val camelName = escapeKeyword(snakeToCamel(p.name))
            val ktType = mapType(p.type)
            val isNull = isNullableType(p.type)
            val nullableSuffix = if (isNull) "?" else ""
            val defaultVal = if (isNull) " = null" else ""
            sb.append("    @SerialName(\"${p.name}\") val $camelName: $ktType$nullableSuffix$defaultVal,\n")
        }
        sb.append("    @SerialName(\"@type\") val tdType: String = \"$constructorName\"\n")
        sb.append(")$extendsBlock\n\n")
    }
    return sb.toString()
}

fun generateSuspendFunction(f: TLFunction): String {
    val sb = StringBuilder()
    val payloadClassName = f.name.capitalizeFirst()
    val resultClassName = mapType(f.resultType)
    
    if (f.description.isNotEmpty()) {
        sb.append("/**\n")
        sb.append(" * ${f.description.replace("\n", "\n * ")}\n")
        f.parameters.forEach { p ->
            if (p.description.isNotEmpty()) {
                sb.append(" * @param ${snakeToCamel(p.name)} ${p.description.replace("\n", " ")}\n")
            }
        }
        sb.append(" */\n")
    }
    
    sb.append("suspend fun TdKtxClient.${f.name}(\n")
    f.parameters.forEach { p ->
        val camelName = escapeKeyword(snakeToCamel(p.name))
        val ktType = mapType(p.type)
        val isNull = isNullableType(p.type)
        val nullableSuffix = if (isNull) "?" else ""
        val defaultVal = if (isNull) " = null" else ""
        sb.append("    $camelName: $ktType$nullableSuffix$defaultVal,\n")
    }
    sb.append("): $resultClassName {\n")
    
    val paramNames = f.parameters.map { escapeKeyword(snakeToCamel(it.name)) }
    sb.append("    val request = $payloadClassName(${paramNames.joinToString(", ")})\n")
    sb.append("    val requestJson = tdJson.encodeToString($payloadClassName.serializer(), request)\n")
    sb.append("    val responseJson = this.sendJson(requestJson)\n")
    sb.append("    return tdJson.decodeFromString($resultClassName.serializer(), responseJson)\n")
    sb.append("}\n\n")
    
    return sb.toString()
}