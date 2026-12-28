/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.pip

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.downloads.reel.MoreSheet
import app.morphe.patches.facebook.downloads.reel.implementClick
import app.morphe.patches.facebook.downloads.reel.rowArguments
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.requireFreeAt
import app.morphe.util.singleOrPatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/** Extension class that answers the active codec row and handles its tap. */
internal const val CODEC_ROW_HANDLER = "Lapp/morphe/extension/facebook/media/CodecInfoRow;"

/** Unique id for the added row in Facebook's More sheet. */
internal const val CODEC_ROW_ID = "hushfacebook_codec_info"

/** Static helper method added onto the More sheet builder class. */
internal const val CODEC_ROW_HELPER = "hushfacebookCodecRow"

private const val CONTEXT = "Landroid/content/Context;"
private const val LIST = "Ljava/util/List;"
private const val STRING = "Ljava/lang/String;"
private const val OBJECT = "Ljava/lang/Object;"

/**
 * Adds a live "Codec: AV1 360p | Opus 48k" row directly inside a playing video/reel's More sheet
 * (alongside Quality settings, Playback speed, Captions, and Clear mode), reusing the exact same
 * verified [MoreSheet] builder hook as [addPictureInPictureRow].
 */
internal fun addCodecInfoRow(sheet: MoreSheet) {
    val builder = sheet.builder
    val context = sheetContext(sheet)
    val list = builder.parameterTypes.map(CharSequence::toString).indices
        .filter { builder.parameterTypes[it].toString() == LIST }
        .singleOrPatchException("$PATCH: the one row list parameter of ${builder.definingClass}->${builder.name}")

    builder.requireFreeAt(PATCH, 0, listOf(0, 1))
    implementClick(sheet, CODEC_ROW_HANDLER)

    val rowParameters = sheet.row.parameterTypes.map(CharSequence::toString)
    val helperParameters = listOf(context.type, LIST)
    val locals = maxOf(16, 9 + rowParameters.size)
    val icon = sheet.clearModeIcon
    val wrap = sheet.iconWrap
    val helper = ImmutableMethod(
        builder.definingClass,
        CODEC_ROW_HELPER,
        helperParameters.map { ImmutableMethodParameter(it, null, null) },
        "V",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(locals + helperParameters.size),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                move-object/from16 v0, p0
                if-eqz v0, :done
                iget-object v1, v0, ${context.field}
                invoke-static { v1 }, $CODEC_ROW_HANDLER->forSheet($CONTEXT)$CODEC_ROW_HANDLER
                move-result-object v7
                if-eqz v7, :done
                check-cast v7, ${sheet.click}
                sget-object v6, ${icon.definingClass}->${icon.name}:${icon.type}
                invoke-static { v6 }, ${wrap.definingClass}->${wrap.name}(${wrap.parameterTypes.single()})${wrap.returnType}
                move-result-object v6
                invoke-static { }, $CODEC_ROW_HANDLER->label()$STRING
                move-result-object v5
                new-instance v8, ${sheet.row.definingClass}
${rowArguments(rowParameters, sheet.click, wrap.returnType, CODEC_ROW_ID)}
                invoke-direct/range { v8 .. v${8 + rowParameters.size} }, ${sheet.row.definingClass}-><init>(${rowParameters.joinToString("")})V
                move-object/from16 v0, p1
                invoke-interface { v0, v8 }, $LIST->add($OBJECT)Z
                :done
                return-void
            """,
        )
    }
    mutableClassDefBy(builder.definingClass).methods.add(helper)

    builder.addInstructions(
        0,
        """
            move-object/from16 v0, ${builder.parameterRegister(context.parameter)}
            move-object/from16 v1, ${builder.parameterRegister(list)}
            invoke-static { v0, v1 }, ${builder.definingClass}->$CODEC_ROW_HELPER(${helperParameters.joinToString("")})V
        """,
    )
}
