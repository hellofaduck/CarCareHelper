package com.carcarehelper.app.ui.plan

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * «Готово» confirmation: the works are done, and the plan decides what
 * follows — the same works replanned for the same horizon ([onReplan]), or
 * plain removal from the list ([onDelete], the row goes DONE and done plans
 * are not listed). Cancel keeps the plan exactly as it was.
 */
@Composable
internal fun PlanDoneDialog(
    planTitle: String,
    onReplan: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(stringResource(R.string.plan_done_title))
        },
        text = {
            Text(stringResource(R.string.plan_done_text, planTitle))
        },
        confirmButton = {
            TextButton(onClick = onReplan) {
                Text(stringResource(R.string.plan_done_replan))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
                TextButton(onClick = onDelete) {
                    Text(stringResource(R.string.plan_done_delete))
                }
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun PlanDoneDialogPreview() {
    CarCareHelperTheme {
        PlanDoneDialog(
            planTitle = "ТО-5",
            onReplan = {},
            onDelete = {},
            onDismiss = {},
        )
    }
}
