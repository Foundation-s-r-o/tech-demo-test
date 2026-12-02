import Yup from '@common/yup'
import i18n from '@common/i18n'

export const ForgotPasswordSchema = Yup.object().shape({
    email: Yup.string().email().required(),
})

export interface ForgotPasswordValues {
    email: string
}

export const ResetPasswordSchema = Yup.object().shape({
    newPassword: Yup.string().required(),
    confirmPassword: Yup.string()
        .required()
        .oneOf([Yup.ref('newPassword')], () => i18n.t('component.passwordReset.mismatch')),
})

export interface ResetPasswordValues {
    newPassword: string
    confirmPassword: string
}

/** RFC 7807 body of the reset endpoints (see PasswordResetController). */
export interface ResetProblem {
    code?: 'invalid_token' | 'password_policy'
    violations?: string[]
}
