package kr.snu.etlassistant.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import kr.snu.etlassistant.chat.Brand
import kr.snu.etlassistant.chat.BrandWordmark
import kr.snu.etlassistant.chat.PrivacyPolicyActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import kr.snu.etlassistant.etl.School
import com.wanted.android.wanted.design.actions.button.WantedButton
import com.wanted.android.wanted.design.actions.button.textbutton.WantedTextButton
import com.wanted.android.wanted.design.actions.chip.WantedChip
import com.wanted.android.wanted.design.input.input.control.CheckBoxState
import com.wanted.android.wanted.design.input.input.control.CheckBoxStyle
import com.wanted.android.wanted.design.input.input.control.WantedCheckBox
import com.wanted.android.wanted.design.input.textinput.textfield.WantedTextField
import com.wanted.android.wanted.design.input.textinput.textfield.WantedTextFieldDefaults
import com.wanted.android.wanted.design.loading.loading.WantedCircularProgressIndicator
import com.wanted.android.wanted.design.navigations.progressindicator.WantedLinearProgressIndicator
import com.wanted.android.wanted.design.theme.DesignSystemTheme
import com.wanted.android.wanted.design.util.ButtonSize
import com.wanted.android.wanted.design.util.ButtonType
import com.wanted.android.wanted.design.util.ButtonVariant
import kr.snu.etlassistant.chat.NotifyUiFormat
import kr.snu.etlassistant.codex.AccountInfo
import kr.snu.etlassistant.codex.LoginKind
import kr.snu.etlassistant.codex.SessionState
import kr.snu.etlassistant.notify.BatteryOpt
import kr.snu.etlassistant.phase0.R

/** 화면이 바깥(액티비티, 세션, 시스템)에 부탁하는 일들. */
class OnboardingActions(
    /** 앱 안 서울대 로그인 화면으로 eTL을 연결한다([EtlLoginActivity]). */
    val loginWithSnu: () -> Unit,
    val openEtlSettings: () -> Unit,
    val readClipboard: () -> String?,
    val requestNotifications: () -> Unit,
    /** 배터리 최적화 예외를 요청한다(시스템 창). */
    val requestBatteryExemption: () -> Unit,
    val ensureSession: () -> Unit,
    val retrySession: () -> Unit,
    val loginBrowser: () -> Unit,
    val loginDevice: () -> Unit,
    val cancelLogin: () -> Unit,
    val reopenLogin: (String) -> Unit,
    val copyCode: (String) -> Unit,
    val applyNotifications: () -> Unit,
    /** 시각 선택 창을 띄운다(하루 중 분). */
    val pickTime: (initial: Int, onPicked: (Int) -> Unit) -> Unit,
    val finish: (prefill: String?) -> Unit,
    /** "이미 영민이를 써봤어요": 다른 기기에서 만든 연동 파일을 고른다(기기 간 연동, 2026-12-08). */
    val importSync: () -> Unit = {},
    /** 완료 화면의 "이번 학기 시험 일정 정리하기": 안내를 끝내고 새 대화에 요청을 바로 보낸다. */
    val finishSemesterSetup: () -> Unit = {},
)

@Composable
fun OnboardingRoot(vm: OnboardingViewModel, a: OnboardingActions) {
    DesignSystemTheme {
        val c = DesignSystemTheme.colors
        BackHandler(enabled = vm.step != Step.WELCOME) { vm.goBack() }
        LaunchedEffect(vm.step) { if (vm.step == Step.LOGIN) a.ensureSession() }

        Column(
            Modifier
                .fillMaxSize()
                .background(c.backgroundNeutralPrimary)
                .systemBarsPadding()
                .imePadding()
        ) {
            TopProgress(vm.step, school = vm.canChooseSchool) { vm.goBack() }
            AnimatedContent(
                targetState = vm.step,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                modifier = Modifier.weight(1f),
                label = "step",
            ) { step ->
                when (step) {
                    Step.WELCOME -> WelcomeStep(vm, a.importSync) { vm.startFromWelcome() }
                    Step.SCHOOL -> SchoolStep(vm)
                    Step.TOKEN -> TokenStep(vm, a)
                    Step.LOGIN -> LoginStep(vm, a)
                    Step.NOTIFY -> NotifyStep(vm, a)
                    Step.MEAL -> MealStep(vm)
                    Step.DONE -> DoneStep(vm, a)
                }
            }
        }
    }
}

/**
 * 환영 단계만 그린다(디버그 빌드의 미리보기 화면용). 뷰모델을 만들지 않으므로 완료 여부나 저장된 설정을 바꾸지 않는다.
 * 틀은 [OnboardingRoot]와 같다.
 */
@Composable
internal fun OnboardingWelcomeOnly(onStart: () -> Unit) {
    DesignSystemTheme {
        Column(
            Modifier
                .fillMaxSize()
                .background(DesignSystemTheme.colors.backgroundNeutralPrimary)
                .systemBarsPadding()
        ) {
            TopProgress(Step.WELCOME) {}
            Box(Modifier.weight(1f)) { WelcomeStep(null, onStart = onStart) }
        }
    }
}

@Composable
private fun TopProgress(step: Step, school: Boolean = false, onBack: () -> Unit) {
    val c = DesignSystemTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (step != Step.WELCOME) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "이전", tint = c.foregroundNeutralPrimary)
            }
        } else {
            Spacer(Modifier.width(48.dp))
        }
        Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            WantedLinearProgressIndicator(currentProgress = OnboardingLogic.progress(step, skipMeal = !kr.snu.etlassistant.etl.School.current.meal, school = school), modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.width(48.dp))
    }
}

// ---- 공통 틀 ----------------------------------------------------------------

@Composable
private fun StepFrame(
    title: String,
    subtitle: String? = null,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            header?.invoke(this)
            Text(title, style = t.title1Bold, color = c.foregroundNeutralPrimary)
            if (subtitle != null) {
                Spacer(Modifier.height(10.dp))
                Text(subtitle, style = t.body1ReadingRegular, color = c.foregroundNeutralSecondary)
            }
            Spacer(Modifier.height(28.dp))
            content()
            Spacer(Modifier.height(24.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = bottom,
        )
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean = true, loading: Boolean = false, onClick: () -> Unit) {
    WantedButton(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        type = ButtonType.PRIMARY,
        size = ButtonSize.LARGE,
        variant = ButtonVariant.SOLID,
        enabled = enabled,
        isLoading = loading,
        onClick = onClick,
    )
}

@Composable
private fun SecondaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    WantedButton(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        type = ButtonType.ASSISTIVE,
        size = ButtonSize.LARGE,
        variant = ButtonVariant.OUTLINED,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = DesignSystemTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surfaceNeutralSecondary) // surfaceNeutralPrimary는 배경과 같은 흰색이라 카드로 보이지 않는다
            .padding(16.dp),
        content = content,
    )
}

@Composable
private fun StatusCard(text: String, positive: Boolean = true) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (positive) c.surfacePositivePrimary else c.surfaceNegativePrimary)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = if (positive) c.foregroundPositivePrimary else c.foregroundNegativePrimary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(text, style = t.body1Medium, color = c.foregroundNeutralPrimary)
    }
}

// ---- 1. 환영 ----------------------------------------------------------------

@Composable
private fun WelcomeStep(vm: OnboardingViewModel?, importSync: () -> Unit = {}, onStart: () -> Unit) {
    val context = LocalContext.current
    StepFrame(
        title = "안녕하세요,\n영민이예요",
        subtitle = "마감과 공지는 챙기고, 궁금한 건 물어보고, 강의 파일은 바로 받아 보세요.",
        header = {
            Image(
                painter = painterResource(R.drawable.etl_logo),
                contentDescription = "영민이(${Brand.ENGLISH_NAME}) 로고",
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(112.dp)
                    .clip(RoundedCornerShape(24.dp)),
            )
            Spacer(Modifier.height(10.dp))
            // 로고 설명에 이미 들어 있으므로 화면 읽기에서는 한 번만 읽히게 뺀다.
            BrandWordmark(Modifier.align(Alignment.CenterHorizontally).clearAndSetSemantics { })
            Spacer(Modifier.height(20.dp))
        },
        bottom = {
            PrimaryButton("시작하기", enabled = vm?.importing != true, onClick = onStart)
            // 기기 간 연동(2026-12-08): 다른 기기에서 쓰던 정보를 파일에서 가져오고 안내를 이어 간다.
            if (vm != null && !vm.demoMode) {
                NamedTextButton(text = if (vm.importing) "가져오는 중…" else "이미 영민이를 써봤어요 (정보 연동하기)", modifier = Modifier.fillMaxWidth(),
                    onClick = { if (!vm.importing) importSync() })
                vm.importError?.let { Text(it, style = DesignSystemTheme.typography.caption1Regular, color = DesignSystemTheme.colors.foregroundNegativePrimary) }
                Text("쓰던 기기에서 설정 → 기기 간 연동으로 만든 파일을 골라요. 학교·ChatGPT 로그인은 기기마다 다시 해야 해요.",
                    style = DesignSystemTheme.typography.caption1Regular, color = DesignSystemTheme.colors.foregroundNeutralTertiary,
                    modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FeatureRow(Icons.Outlined.NotificationsNone, "마감·공지 알림", "마감이 다가오면 미리 알려드려요")
            FeatureRow(Icons.Outlined.ChatBubbleOutline, "채팅으로 물어보기", "이번 주 할 일, 제출 확인, 파일 내용까지")
            FeatureRow(Icons.Outlined.FileDownload, "강의 파일 받기", "필요한 자료를 폰에 바로 저장해요")
        }
        Spacer(Modifier.height(24.dp))
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = DesignSystemTheme.colors.foregroundNeutralSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("개발자는 개인정보를 수집하지 않아요", style = DesignSystemTheme.typography.body2Bold, color = DesignSystemTheme.colors.foregroundNeutralPrimary)
            }
            Spacer(Modifier.height(6.dp))
            NamedTextButton(text = "개인정보 처리방침 읽기", onClick = {
                context.startActivity(PrivacyPolicyActivity.intent(context))
            })
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "영민이는 공식 앱이 아니에요.",
            style = DesignSystemTheme.typography.caption1Regular,
            color = DesignSystemTheme.colors.foregroundNeutralTertiary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun FeatureRow(icon: ImageVector, title: String, desc: String) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(c.surfaceBrandSubtle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = c.foregroundBrandPrimary, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = t.headline1Bold, color = c.foregroundNeutralPrimary)
            Spacer(Modifier.height(2.dp))
            Text(desc, style = t.body2Regular, color = c.foregroundNeutralSecondary)
        }
    }
}

// ---- 1-1. 학교 고르기 ---------------------------------------------------

@Composable
private fun SchoolStep(vm: OnboardingViewModel) =
    SchoolStep(vm.pickedSchool, onPick = vm::chooseSchool, onNext = vm::goNext)

/** 디버그 미리보기용: 학교 고르기 화면만(저장 상태를 건드리지 않음, 고르면 화면 안에서만 바뀐다). */
@Composable
internal fun OnboardingSchoolOnly(onNext: () -> Unit) {
    var picked by remember { mutableStateOf<School?>(null) }
    DesignSystemTheme {
        Column(
            Modifier
                .fillMaxSize()
                .background(DesignSystemTheme.colors.backgroundNeutralPrimary)
                .systemBarsPadding()
        ) {
            TopProgress(Step.SCHOOL, school = true) {}
            Box(Modifier.weight(1f)) { SchoolStep(picked, onPick = { picked = it }, onNext = onNext) }
        }
    }
}

@Composable
private fun SchoolStep(picked: School?, onPick: (School) -> Unit, onNext: () -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    StepFrame(
        title = "어느 학교에 다니세요?",
        subtitle = "학교 계정으로 과제·마감을 가져와요",
        bottom = {
            PrimaryButton("다음", enabled = OnboardingLogic.canContinue(Step.SCHOOL, false, schoolChosen = picked != null), onClick = onNext)
        },
    ) {
        // 한 줄에 셋(다섯 학교가 한 줄이면 이름이 두 줄로 깨진다).
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (row in School.entries.chunked(3)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (s in row) SchoolTile(s, selected = picked == s, onClick = { onPick(s) }, modifier = Modifier.weight(1f))
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("영민이는 비공식 앱이에요.", style = t.caption1Regular, color = c.foregroundNeutralTertiary)
    }
}

@Composable
private fun SchoolTile(s: School, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val c = DesignSystemTheme.colors
    val shape = RoundedCornerShape(16.dp)
    // 공식 로고·교표 모양은 쓰지 않고 이니셜만. 색은 학교 상징색 계열(공식 지정색 아님): 서울대 남색, 연세대 로열 블루, KAIST 밝은 파랑.
    // 연세대·KAIST는 명도로 구분하고, 흰 글자 대비 4.5:1 이상. 다크에서는 어두운 타일과 구분되게 남색·로열 블루를 한 단계 밝게.
    val dark = isSystemInDarkTheme()
    val bg = when (s) {
        School.SNU -> if (dark) Color(0xFF3B4C8F) else Color(0xFF22306B)
        School.YONSEI -> if (dark) Color(0xFF2B5FD6) else Color(0xFF1D4EC0)
        School.KAIST -> Color(0xFF1479C9) // 더 밝히면 흰 글자 대비가 4.5:1 아래로 내려간다
        School.KOREA -> Color(0xFF8B0029) // 크림슨 계열(흰 글자 대비 4.5:1 이상)
        School.SOGANG -> Color(0xFFB5122E) // 서강 붉은색 계열, 고려대 크림슨보다 밝은 빨강(흰 글자 대비 4.5:1 이상)
    }
    val fg = Color.White
    BoxWithConstraints(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(if (selected) c.surfaceBrandSubtle else c.surfaceNeutralSecondary)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.foregroundBrandPrimary else c.lineNeutralPrimary, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
    ) {
        val emblem = maxWidth * 0.45f
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier.size(emblem).clip(RoundedCornerShape(emblem * 0.28f)).background(bg).padding(emblem * 0.1f),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    s.emblem,
                    style = DesignSystemTheme.typography.body1Bold.copy(color = fg, textAlign = TextAlign.Center),
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 22.sp),
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                s.schoolName,
                style = if (selected) DesignSystemTheme.typography.label2Bold else DesignSystemTheme.typography.label2Medium,
                color = c.foregroundNeutralPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) Icon(
            Icons.Filled.CheckCircle, contentDescription = null, tint = c.foregroundBrandPrimary,
            modifier = Modifier.align(Alignment.TopEnd).size(20.dp),
        )
    }
}

// ---- 2. eTL 토큰 ---------------------------------------------------------------

@Composable
private fun TokenStep(vm: OnboardingViewModel, a: OnboardingActions) {
    if (!vm.school.isSnu) return MoodleTokenStep(vm, a, vm.school)
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val state = vm.tokenState
    val saved = state is TokenState.Saved
    val paste = vm.showPaste
    StepFrame(
        title = "eTL에 연결할게요",
        subtitle = "연결하면 앱이 eTL을 읽기 전용으로 조회해요. 제출이나 수정은 하지 않아요.",
        bottom = {
            when {
                // 가상 eTL: 토큰을 바꾸거나 서울대 로그인으로 가는 길을 두지 않는다(끝내기는 설정에서).
                saved && vm.demoMode -> PrimaryButton("다음") { vm.goNext() }
                saved -> {
                    PrimaryButton("다음") { vm.goNext() }
                    NamedTextButton(text = "다른 토큰으로 바꾸기", modifier = Modifier.fillMaxWidth(), onClick = { vm.replaceToken() })
                }
                paste -> {
                    PrimaryButton(
                        "확인하고 저장",
                        enabled = OnboardingLogic.isPlausibleEtlToken(vm.tokenInput) && state !is TokenState.Checking,
                        loading = state is TokenState.Checking,
                    ) { vm.checkAndSaveToken() }
                    NamedTextButton(text = "서울대 로그인으로 연결하기", modifier = Modifier.fillMaxWidth(), onClick = { vm.showPaste = false })
                }
                else -> {
                    PrimaryButton("서울대 로그인으로 연결", enabled = state !is TokenState.Checking) { a.loginWithSnu() }
                    Text(
                        SNU_LOGIN_NOTE,
                        style = t.caption1Regular,
                        color = c.foregroundNeutralSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    NamedTextButton(text = "직접 발급해서 붙여넣기", modifier = Modifier.fillMaxWidth(), onClick = { vm.showPaste = true })
                    // 서울대 계정이 없는 사람(스토어 심사 등)용. 처음 쓰는 폰에서만 보인다.
                    if (vm.canEnterDemo) {
                        NamedTextButton(text = "가상 eTL로 테스트하기", modifier = Modifier.fillMaxWidth(), onClick = { vm.enterDemo() })
                    }
                }
            }
            if (!saved && vm.hasStoredToken) {
                NamedTextButton(text = "기존 토큰 그대로 쓰기", modifier = Modifier.fillMaxWidth(), onClick = { vm.keepExistingToken() })
            }
        },
    ) {
        if (saved && vm.demoMode) {
            StatusCard("가상 eTL로 연결됐어요")
            Spacer(Modifier.height(12.dp))
            Text(
                "서울대 계정 없이 가상 과목·과제·공지·성적·시간표로 앱을 써 볼 수 있어요. 실제 eTL에는 연결하지 않고, 실제 캘린더에도 넣지 않아요.\n\n" +
                    "비서의 답변은 다음 단계에서 로그인하는 ChatGPT 계정으로 만들어요. 가상 자료를 조회한 내용도 질문과 함께 OpenAI로 전달돼요. ChatGPT 계정이 없으면 'ChatGPT 없이 체험하기'로 정해 둔 질문만 기기 안에서 써 볼 수 있어요.\n\n" +
                    "실제 eTL을 쓰려면 설정 → 가상 eTL 끝내기를 눌러 주세요. 가상으로 만든 대화와 일정은 그때 모두 지워요.",
                style = t.body2Regular,
                color = c.foregroundNeutralSecondary,
            )
        } else if (saved) {
            val name = (state as TokenState.Saved).name
            StatusCard(if (name != null) "${name}님으로 연결됐어요" else "이미 연결돼 있어요")
            Spacer(Modifier.height(12.dp))
            Text(
                "토큰은 이 폰에 암호화돼 저장됐어요. 이제 마감, 공지, 파일을 조회할 수 있어요.",
                style = t.body2Regular,
                color = c.foregroundNeutralSecondary,
            )
        } else if (!paste) {
            Card {
                Step("1", "서울대 로그인 화면에서 평소처럼 로그인해요")
                Spacer(Modifier.height(10.dp))
                Step("2", "영민이가 eTL 토큰을 만들어 이 폰에 저장해요")
                Spacer(Modifier.height(10.dp))
                Step("3", "로그인 기록은 바로 지워요")
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "eTL 설정의 토큰 목록에 '영민이 (기기 이름)'이 생겨요. 필요 없어지면 거기서 지울 수 있어요.",
                style = t.body2Regular,
                color = c.foregroundNeutralSecondary,
            )
            (state as? TokenState.Error)?.let {
                Spacer(Modifier.height(12.dp))
                StatusCard(it.message, positive = false)
            }
        } else {
            Card {
                Step("1", "아래 버튼으로 eTL 설정 페이지를 열어요")
                Spacer(Modifier.height(10.dp))
                Step("2", "'새 액세스 토큰'을 만들어요 (용도는 아무거나)")
                Spacer(Modifier.height(10.dp))
                Step("3", "만들어진 토큰을 복사해서 돌아오면 자동으로 채워요")
            }
            Spacer(Modifier.height(12.dp))
            SecondaryButton("eTL 설정 페이지 열기") { a.openEtlSettings() }
            Spacer(Modifier.height(24.dp))
            WantedTextField(
                text = vm.tokenInput,
                placeholder = "토큰을 붙여넣어 주세요",
                title = "eTL 토큰",
                description = (state as? TokenState.Error)?.message ?: "이 폰의 Keystore에 암호화해서 저장해요. 설정에서 언제든 삭제할 수 있어요.",
                status = if (state is TokenState.Error) WantedTextFieldDefaults.Status.Negative else WantedTextFieldDefaults.Status.Normal,
                trailingButton = "붙여넣기",
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                onClickTrailingButton = { a.readClipboard()?.trim()?.takeIf { it.isNotEmpty() }?.let { vm.tokenInput = it } },
                onValueChange = { vm.tokenInput = it },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Moodle 학교(연세대 LearnUs 등): 그 학교 로그인으로만 연결한다(붙여넣기·가상 eTL 없음). */
@Composable
private fun MoodleTokenStep(vm: OnboardingViewModel, a: OnboardingActions, school: kr.snu.etlassistant.etl.School) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val state = vm.tokenState
    val lms = school.lmsName
    StepFrame(
        title = "${lms}에 연결할게요",
        subtitle = (if (school.cookieLogin) "${school.ssoName} 웹 로그인으로 연결할게요. " else "") +
            "연결하면 앱이 ${lms}에서 정보를 읽기만 해요. 제출이나 수정은 하지 않아요.",
        bottom = {
            if (state is TokenState.Saved) PrimaryButton("다음") { vm.goNext() }
            else PrimaryButton("${school.ssoName} 로그인으로 연결", enabled = state !is TokenState.Checking) { a.loginWithSnu() }
        },
    ) {
        if (state is TokenState.Saved) {
            StatusCard(state.name?.let { "${it}님으로 연결됐어요" } ?: "이미 연결돼 있어요")
        } else {
            Card {
                Step("1", "${school.ssoName} 로그인 화면에서 평소처럼 로그인해요")
                Spacer(Modifier.height(10.dp))
                Step("2", if (school.cookieLogin) "영민이가 ${lms} 로그인 세션을 이 폰에 암호화해 저장해요" else "영민이가 ${lms} 연결 키를 받아 이 폰에 암호화해 저장해요")
                Spacer(Modifier.height(10.dp))
                Step("3", "로그인 기록은 바로 지워요")
            }
            Spacer(Modifier.height(12.dp))
            Text(
                if (school.cookieLogin) "과제·마감·강의자료·성적·공지를 볼 수 있어요. 게시판과 강의계획서는 아직 볼 수 없어요. 로그인 세션이 끝나면 다시 로그인해 달라고 알려 드려요."
                else "과제·마감·강의자료·성적과 공지 게시판의 공지를 볼 수 있어요. 다른 게시판과 강의계획서는 아직 볼 수 없어요.",
                style = t.body2Regular,
                color = c.foregroundNeutralSecondary,
            )
            (state as? TokenState.Error)?.let {
                Spacer(Modifier.height(12.dp))
                StatusCard(it.message, positive = false)
            }
        }
    }
}

/** "서울대 로그인으로 연결" 버튼 아래 안내(첫 실행 안내와 설정이 같이 쓴다). */
const val SNU_LOGIN_NOTE = "서울대 로그인 화면에서 로그인하면 영민이가 eTL 토큰을 만들어 저장해요. 비밀번호는 앱에 저장되지 않아요."

@Composable
private fun Step(no: String, text: String) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(c.surfaceBrandPrimary),
            contentAlignment = Alignment.Center,
        ) {
            Text(no, style = t.caption1Bold, color = c.staticWhite) // 파란 원 위라 테마와 무관하게 흰색
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = t.body2Medium, color = c.foregroundNeutralPrimary)
    }
}

// ---- 3. ChatGPT 로그인 -----------------------------------------------------------

@Composable
private fun LoginStep(vm: OnboardingViewModel, a: OnboardingActions) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val account = vm.account
    val loggedIn = account?.loggedIn == true
    val prompt = vm.loginPrompt
    val ready = vm.sessionState == SessionState.READY

    StepFrame(
        title = "ChatGPT 계정으로\n로그인해요",
        subtitle = "AI 비서는 내 ChatGPT 계정으로 실행돼요. 별도의 API 요금은 없고, 내 플랜의 사용량 안에서 쓰여요.",
        bottom = {
            // 가상 eTL에서 로그인 없이 넘어가면 비서를 못 쓰므로 "나중에" 자리에 체험을 둔다(Play 심사용, codex/TrialAssistant).
            val later: @Composable () -> Unit = {
                when {
                    vm.demoMode && !vm.trial -> NamedTextButton(text = "ChatGPT 없이 체험하기", modifier = Modifier.fillMaxWidth(), onClick = { vm.startTrial() })
                    vm.trial -> NamedTextButton(text = "체험 계속하기", modifier = Modifier.fillMaxWidth(), onClick = { vm.goNext() })
                    else -> NamedTextButton(text = "나중에 할게요", modifier = Modifier.fillMaxWidth(), onClick = { vm.goNext() })
                }
            }
            when {
                // 진행 중인 로그인이 있으면(계정 전환 포함) 로그인 여부와 상관없이 먼저 보여 준다.
                prompt != null -> {
                    SecondaryButton("브라우저 다시 열기") { a.reopenLogin(prompt.url) }
                    // 코드 방식은 평소엔 숨기고, 브라우저 로그인이 막혔을 때만 예비로 보여 준다.
                    if (prompt.kind == LoginKind.BROWSER) {
                        NamedTextButton(
                            text = "브라우저가 안 되나요? 코드로 로그인",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { a.cancelLogin(); a.loginDevice() },
                        )
                    }
                    NamedTextButton(text = "취소", modifier = Modifier.fillMaxWidth(), onClick = { a.cancelLogin() })
                }
                loggedIn -> {
                    PrimaryButton("다음") { vm.goNext() }
                    if (ready) {
                        NamedTextButton(text = "다른 계정으로 로그인", modifier = Modifier.fillMaxWidth(), onClick = { a.loginBrowser() })
                    }
                }
                ready -> {
                    PrimaryButton("ChatGPT로 로그인") { a.loginBrowser() }
                    later()
                }
                vm.sessionState == SessionState.FAILED -> {
                    PrimaryButton("다시 시도") { a.retrySession() }
                    later()
                }
                else -> later()
            }
        },
    ) {
        when {
            prompt != null -> {
                Card {
                    if (prompt.kind == LoginKind.DEVICE_CODE && prompt.code != null) {
                        Text("아래 코드를 브라우저에 붙여넣어 주세요", style = t.body2Regular, color = c.foregroundNeutralSecondary)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            prompt.code,
                            style = t.title1Bold,
                            color = c.foregroundNeutralPrimary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("코드는 복사해 두었어요. 하이픈을 포함해 9자예요.", style = t.caption1Regular, color = c.foregroundNeutralSecondary)
                        Spacer(Modifier.height(10.dp))
                        WantedChip(text = "코드 복사", onClick = { a.copyCode(prompt.code) })
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            WantedCircularProgressIndicator()
                            Spacer(Modifier.width(12.dp))
                            Text("브라우저에서 로그인을 마쳐 주세요", style = t.body1Medium, color = c.foregroundNeutralPrimary)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "승인하면 이 화면이 자동으로 이어져요. 끝나면 알림도 드려요.",
                            style = t.caption1Regular,
                            color = c.foregroundNeutralSecondary,
                        )
                    }
                }
            }
            loggedIn -> {
                val who = when (account?.kind) {
                    AccountInfo.Kind.CHATGPT -> account.email ?: "ChatGPT"
                    AccountInfo.Kind.API_KEY -> "API 키"
                    else -> "계정"
                }
                StatusCard("로그인됐어요 · $who")
                Spacer(Modifier.height(12.dp))
                Text(
                    "다른 계정을 쓰고 싶으면 아래 '다른 계정으로 로그인'을 눌러요. 브라우저에 이미 로그인된 계정이 있으면 그 계정이 먼저 선택될 수 있어요. 원하는 계정이 아니면 로그인 화면에서 계정을 바꿔 주세요.",
                    style = t.caption1Regular,
                    color = c.foregroundNeutralSecondary,
                )
            }
            vm.trial && ready -> StatusCard("ChatGPT 없이 체험 중이에요 · 정해 둔 질문에 예시로 답해요")
            ready -> {
                Card {
                    Text("브라우저로 로그인하면 코드를 입력할 필요 없이 승인만 누르면 돼요.", style = t.body2Regular, color = c.foregroundNeutralSecondary)
                }
            }
            vm.sessionState == SessionState.FAILED -> {
                StatusCard("비서를 시작하지 못했어요${vm.sessionDetail?.let { " · $it" } ?: ""}", positive = false)
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WantedCircularProgressIndicator()
                    Spacer(Modifier.width(12.dp))
                    Text("비서를 준비하고 있어요…", style = t.body1Medium, color = c.foregroundNeutralPrimary)
                }
            }
        }
        vm.loginMessage?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = t.body2Regular, color = c.foregroundNegativePrimary)
        }
    }
}

// ---- 4. 알림 --------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotifyStep(vm: OnboardingViewModel, a: OnboardingActions) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    StepFrame(
        title = "알림을 켜 볼까요?",
        subtitle = "마감과 공지는 AI 없이 앱이 수시로 조용히 확인해서 알려드려요.",
        bottom = {
            PrimaryButton("다음") {
                a.applyNotifications()
                vm.goNext()
            }
            NamedTextButton(text = "나중에 할게요", modifier = Modifier.fillMaxWidth(), onClick = { vm.goNext() })
        },
    ) {
        if (vm.notifyGranted) {
            StatusCard("알림이 허용돼 있어요")
        } else {
            Card {
                Text("알림 권한이 필요해요", style = t.body1Bold, color = c.foregroundNeutralPrimary)
                Spacer(Modifier.height(4.dp))
                Text("허용하지 않으면 마감·공지 알림이 오지 않아요.", style = t.body2Regular, color = c.foregroundNeutralSecondary)
                Spacer(Modifier.height(12.dp))
                SecondaryButton("알림 허용하기") { a.requestNotifications() }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (vm.batteryUnrestricted) {
            StatusCard("배터리 제한 없이 확인할 수 있어요")
        } else {
            Card {
                Text("앱을 닫아도 알림이 오게 하기", style = t.body1Bold, color = c.foregroundNeutralPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "배터리 최적화가 켜져 있으면 앱을 닫아 둘 때 확인이 늦거나 끊길 수 있어요. " + BatteryOpt.NEXT_STEP,
                    style = t.body2Regular, color = c.foregroundNeutralSecondary,
                )
                Spacer(Modifier.height(4.dp))
                Text(BatteryOpt.CAPTION, style = t.caption1Regular, color = c.foregroundNeutralTertiary)
                Spacer(Modifier.height(12.dp))
                SecondaryButton("배터리 제한 풀기") { a.requestBatteryExemption() }
            }
        }
        if (vm.powerSave) {
            Spacer(Modifier.height(8.dp))
            Text(BatteryOpt.POWER_SAVE_HINT, style = t.caption1Regular, color = c.foregroundNeutralTertiary)
        }
        Spacer(Modifier.height(20.dp))
        SwitchRow("마감 임박 알림", NotifyUiFormat.windowsSummary(vm.deadlineWindows) + " (설정에서 바꿀 수 있어요)", vm.deadlineAlerts) { vm.deadlineAlerts = it }
        if (vm.deadlineAlerts) {
            Text(kr.snu.etlassistant.notify.LastHourReminder.QUESTION, style = t.body1Medium, color = c.foregroundNeutralPrimary)
            Spacer(Modifier.height(8.dp))
            kr.snu.etlassistant.notify.LastHourChoices(vm.lastHour) { vm.lastHour = it }
            Spacer(Modifier.height(8.dp))
        }
        SwitchRow("새 공지 알림", "수강 중인 강의에 새 공지가 올라오면", vm.announcementAlerts) { vm.announcementAlerts = it }
        if (vm.askAiNoticeSummary && vm.announcementAlerts) {
            SwitchRow(kr.snu.etlassistant.notify.NoticeAiSummary.TITLE, kr.snu.etlassistant.notify.NoticeAiSummary.DESC, vm.aiNoticeSummary) { vm.aiNoticeSummary = it }
        }
        SwitchRow("정기 브리핑", "마감·누락·새 공지를 한 번에 요약해서", vm.briefEnabled) { vm.briefEnabled = it }
        if (vm.briefEnabled) {
            Spacer(Modifier.height(8.dp))
            // 한 줄에 다 안 들어가면 다음 줄로 넘긴다(옆으로 밀어야만 보이는 선택지는 놓치기 쉽고, 잘리기까지 했다).
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (m in OnboardingLogic.briefTimeChoices) {
                    WantedChip(
                        text = NotifyUiFormat.formatTime(m, is24h = false),
                        isActive = vm.briefMinutes == m,
                        onClick = { vm.briefMinutes = m },
                    )
                }
                // 목록에 없는 시각은 "직접 선택"으로 고른다. 고른 뒤에는 그 시각이 칩에 보인다.
                val custom = vm.briefMinutes !in OnboardingLogic.briefTimeChoices
                WantedChip(
                    text = if (custom) NotifyUiFormat.formatTime(vm.briefMinutes, is24h = false) + " · 바꾸기" else "직접 선택",
                    isActive = custom,
                    onClick = { a.pickTime(vm.briefMinutes) { vm.briefMinutes = it } },
                )
            }
        }
        SwitchRow("방해 금지 시간", "이 시간에는 마감·공지 알림을 미뤘다가 끝나면 보내줘요(브리핑과 직접 정한 알림은 그대로)", vm.quietEnabled) { vm.quietEnabled = it }
        if (vm.quietEnabled) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WantedChip(text = NotifyUiFormat.formatTime(vm.quietStart, is24h = false) + " 부터", isActive = true,
                    onClick = { a.pickTime(vm.quietStart) { vm.quietStart = it } })
                WantedChip(text = NotifyUiFormat.formatTime(vm.quietEnd, is24h = false) + " 까지", isActive = true,
                    onClick = { a.pickTime(vm.quietEnd) { vm.quietEnd = it } })
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(kr.snu.etlassistant.files.CLEANUP_QUESTION, style = t.body1Bold, color = c.foregroundNeutralPrimary)
        Spacer(Modifier.height(4.dp))
        Text(kr.snu.etlassistant.files.CLEANUP_DESC, style = t.body2Regular, color = c.foregroundNeutralSecondary)
        Spacer(Modifier.height(10.dp))
        kr.snu.etlassistant.files.CleanupChoices(vm.cleanupPeriod) { vm.cleanupPeriod = it }
        Spacer(Modifier.height(6.dp))
        Text(kr.snu.etlassistant.files.CLEANUP_KEEP_HINT, style = t.caption1Regular, color = c.foregroundNeutralTertiary)
    }
}

@Composable
private fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = t.body1Medium, color = c.foregroundNeutralPrimary)
            Spacer(Modifier.height(2.dp))
            Text(desc, style = t.caption1Regular, color = c.foregroundNeutralSecondary)
        }
        WantedCheckBox(
            onCheckedChange = onChange,
            // 접근성에서는 줄(이름·켬/끔)이 스위치다. 안의 스위치가 이름 없는 버튼으로 따로 잡히지 않게 한다.
            modifier = Modifier.clearAndSetSemantics { },
            style = CheckBoxStyle.Switch,
            checkState = if (checked) CheckBoxState.Checked else CheckBoxState.Unchecked,
        )
    }
}

/**
 * Montage 글자 버튼은 글자가 접근성 트리에 나오지 않고, modifier는 누르는 영역 안쪽 노드에 붙는다(누르는 노드는 이름 없는 버튼).
 * 바깥을 이름·역할·누르기가 있는 버튼 노드 하나로 바꾼다(TalkBack·자동 탐색용, 터치는 그대로 안의 버튼이 받는다).
 */
@Composable
private fun NamedTextButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.clearAndSetSemantics { contentDescription = text; role = Role.Button; onClick(label = null) { onClick(); true } }, propagateMinConstraints = true) {
        WantedTextButton(text = text, onClick = onClick)
    }

// ---- 5. 학식 알림 ------------------------------------------------------------------

@Composable
private fun MealStep(vm: OnboardingViewModel) {
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    val s = vm.meal
    StepFrame(
        title = "자주 가는 식당을 골라 볼까요?",
        subtitle = kr.snu.etlassistant.meal.MEAL_PICK_DESC,
        bottom = {
            PrimaryButton("다음", enabled = s.restaurants.isNotEmpty()) {
                vm.applyMealChoices(skip = false)
                vm.goNext()
            }
            NamedTextButton(text = "건너뛰기", modifier = Modifier.fillMaxWidth(), onClick = {
                vm.applyMealChoices(skip = true)
                vm.goNext()
            })
        },
    ) {
        kr.snu.etlassistant.meal.MealRestaurantPicker(s.restaurants, onToggle = { id ->
            vm.meal = s.copy(restaurants = kr.snu.etlassistant.meal.toggleRestaurant(s.restaurants, id))
        })
        Spacer(Modifier.height(24.dp))
        Text("알림 받을 끼니", style = t.body1Bold, color = c.foregroundNeutralPrimary)
        Spacer(Modifier.height(4.dp))
        Text("메뉴가 없는 날(휴무·방학)은 알리지 않아요. 시각은 설정 → 학식 알림에서 바꿀 수 있어요.", style = t.body2Regular, color = c.foregroundNeutralSecondary)
        Spacer(Modifier.height(10.dp))
        kr.snu.etlassistant.meal.MealTimeChips(s) { m -> vm.meal = s.copy(enabled = s.enabled + (m to !s.isOn(m))) }
    }
}

// ---- 6. 완료 --------------------------------------------------------------------

@Composable
private fun DoneStep(vm: OnboardingViewModel, a: OnboardingActions) {
    val suggestions = rememberSuggestionQuestions()
    val semester = remember { vm.semesterSetupVisible() }
    val c = DesignSystemTheme.colors
    val t = DesignSystemTheme.typography
    StepFrame(
        title = "준비됐어요!",
        subtitle = "이렇게 물어볼 수 있어요. 눌러서 바로 시작해 보세요.",
        bottom = { PrimaryButton("비서 시작하기") { a.finish(null) } },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (semester) kr.snu.etlassistant.chat.SemesterSetupCard(kr.snu.etlassistant.etl.School.current.isSnu, a.finishSemesterSetup,
                modifier = Modifier.padding(bottom = 6.dp))
            for (s in suggestions) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.surfaceNeutralSecondary)
                        .clickable { a.finish(s) }
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, tint = c.foregroundBrandPrimary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(s, style = t.body1Medium.copy(fontWeight = FontWeight.Medium), color = c.foregroundNeutralPrimary)
                }
            }
        }
    }
}
