package app.pwhs.blockads.protonvpn.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.protonvpn.R
import app.pwhs.blockads.protonvpn.ui.ProtonVpnUiIntent
import app.pwhs.blockads.protonvpn.ui.ProtonVpnUiState

private val ProtonAccent = Color(0xFF6D4AFF)

@Composable
fun ProtonLoginCard(
    state: ProtonVpnUiState,
    onIntent: (ProtonVpnUiIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        // Hero brand header
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = ProtonAccent.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, ProtonAccent.copy(alpha = 0.25f)),
                modifier = Modifier.size(76.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(R.drawable.ic_proton_vpn),
                        contentDescription = stringResource(R.string.proton_title),
                        modifier = Modifier.size(44.dp),
                    )
                }
            }

            Text(
                text = if (state.isAwaitingTwoFactor) {
                    stringResource(R.string.proton_2fa_title)
                } else {
                    stringResource(R.string.proton_title)
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )

            Text(
                text = if (state.isAwaitingTwoFactor) {
                    stringResource(R.string.proton_2fa_subtitle)
                } else {
                    stringResource(R.string.proton_subtitle)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }

        // Form card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        ) {
            AnimatedContent(
                targetState = state.isAwaitingTwoFactor,
                label = "proton_login_step",
            ) { awaitingTwoFactor ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (awaitingTwoFactor) {
                        TwoFactorForm(state = state, onIntent = onIntent)
                    } else {
                        CredentialsForm(state = state, onIntent = onIntent)
                    }
                }
            }
        }

        // Privacy note
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(16.dp),
                )
                Text(
                    text = stringResource(R.string.proton_disclaimer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CredentialsForm(
    state: ProtonVpnUiState,
    onIntent: (ProtonVpnUiIntent) -> Unit,
) {
    OutlinedTextField(
        value = state.username,
        onValueChange = { onIntent(ProtonVpnUiIntent.UsernameChanged(it)) },
        label = { Text(stringResource(R.string.proton_username)) },
        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
        singleLine = true,
        enabled = !state.isLoading,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
        value = state.password,
        onValueChange = { onIntent(ProtonVpnUiIntent.PasswordChanged(it)) },
        label = { Text(stringResource(R.string.proton_password)) },
        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
        trailingIcon = {
            IconButton(onClick = { onIntent(ProtonVpnUiIntent.TogglePasswordVisibility) }) {
                Icon(
                    imageVector = if (state.isPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = null,
                )
            }
        },
        visualTransformation = if (state.isPasswordVisible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        singleLine = true,
        enabled = !state.isLoading,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onIntent(ProtonVpnUiIntent.SubmitLogin) }),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(modifier = Modifier.height(2.dp))

    Button(
        onClick = { onIntent(ProtonVpnUiIntent.SubmitLogin) },
        enabled = !state.isLoading && state.username.isNotBlank() && state.password.isNotBlank(),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ProtonAccent, contentColor = Color.White),
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
    ) {
        if (state.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = Color.White,
            )
        } else {
            Text(
                text = stringResource(R.string.proton_sign_in),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun TwoFactorForm(
    state: ProtonVpnUiState,
    onIntent: (ProtonVpnUiIntent) -> Unit,
) {
    OutlinedTextField(
        value = state.twoFactorCode,
        onValueChange = { onIntent(ProtonVpnUiIntent.TwoFactorCodeChanged(it)) },
        label = { Text(stringResource(R.string.proton_2fa_hint)) },
        leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null) },
        singleLine = true,
        enabled = !state.isLoading,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onIntent(ProtonVpnUiIntent.SubmitTwoFactor) }),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(
            onClick = { onIntent(ProtonVpnUiIntent.CancelTwoFactor) },
            enabled = !state.isLoading,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            Text(stringResource(R.string.proton_cancel))
        }
        Button(
            onClick = { onIntent(ProtonVpnUiIntent.SubmitTwoFactor) },
            enabled = !state.isLoading && state.twoFactorCode.length == 6,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ProtonAccent, contentColor = Color.White),
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            if (state.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
            } else {
                Text(stringResource(R.string.proton_2fa_verify), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ProtonLoginCardPreview() {
    MaterialTheme {
        ProtonLoginCard(
            state = ProtonVpnUiState(username = "user@proton.me"),
            onIntent = {},
            modifier = Modifier.padding(16.dp),
        )
    }
}
