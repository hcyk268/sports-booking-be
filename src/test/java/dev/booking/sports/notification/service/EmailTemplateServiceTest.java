package dev.booking.sports.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import dev.booking.sports.notification.service.EmailTemplateService.RenderedEmail;

class EmailTemplateServiceTest {

	private EmailTemplateService emailTemplateService;

	@BeforeEach
	void setUp() {
		ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
		resolver.setPrefix("templates/");
		resolver.setSuffix(".html");
		resolver.setTemplateMode(TemplateMode.HTML);
		resolver.setCharacterEncoding("UTF-8");

		SpringTemplateEngine engine = new SpringTemplateEngine();
		engine.setTemplateResolver(resolver);
		emailTemplateService = new EmailTemplateService(engine);
	}

	@Test
	void verification_rendersSubjectAndBody() {
		RenderedEmail email = emailTemplateService.verification("Minh Anh", "https://app.example/verify?token=abc");

		assertThat(email.subject()).isEqualTo("Kích hoạt tài khoản Sports Booking");
		assertValidEmailDocument(email.htmlBody());
		assertThat(email.htmlBody()).contains("Minh Anh", "https://app.example/verify?token=abc", "Sports Booking", "Kích hoạt tài khoản");
	}

	@Test
	void passwordReset_rendersOtpAndTtl() {
		RenderedEmail email = emailTemplateService.passwordReset("Minh Anh", "123456", Duration.ofMinutes(10));

		assertThat(email.subject()).isEqualTo("Mã xác thực đặt lại mật khẩu");
		assertValidEmailDocument(email.htmlBody());
		assertThat(email.htmlBody()).contains("123456", "10", "Đặt lại mật khẩu");
	}

	@Test
	void passwordChangeOtp_rendersOtpAndTtl() {
		RenderedEmail email = emailTemplateService.passwordChangeOtp("Minh Anh", "654321", Duration.ofMinutes(5));

		assertThat(email.subject()).isEqualTo("Mã xác thực đổi mật khẩu");
		assertValidEmailDocument(email.htmlBody());
		assertThat(email.htmlBody()).contains("Minh Anh", "654321", "5", "Xác nhận đổi mật khẩu");
	}

	@Test
	void passwordChanged_rendersRecipientName() {
		RenderedEmail email = emailTemplateService.passwordChanged("Minh Anh");

		assertThat(email.subject()).isEqualTo("Mật khẩu của bạn đã được thay đổi");
		assertValidEmailDocument(email.htmlBody());
		assertThat(email.htmlBody()).contains("Minh Anh", "Đã đăng xuất trên mọi thiết bị");
	}

	@Test
	void adminUserProvisioned_rendersCredentialsAndEscapesUntrustedFields() {
		RenderedEmail email = emailTemplateService.adminUserProvisioned(
				"<b>Minh Anh</b>",
				"user@example.com",
				"Temp<Pass>123",
				"https://app.example/login");

		assertThat(email.subject()).isEqualTo("Tài khoản Sports Booking của bạn đã được tạo");
		assertValidEmailDocument(email.htmlBody());
		assertThat(email.htmlBody())
				.contains("&lt;b&gt;Minh Anh&lt;/b&gt;", "user@example.com", "Temp&lt;Pass&gt;123", "https://app.example/login", "Đăng nhập ngay")
				.doesNotContain("<b>Minh Anh</b>", "<Pass>");
	}

	@Test
	void rolePermissionChangeOtp_rendersRoleCodeOtpAndTtl() {
		RenderedEmail email = emailTemplateService.rolePermissionChangeOtp("Quản trị viên", "PROVIDER", "789012", Duration.ofMinutes(10));

		assertThat(email.subject()).isEqualTo("Mã xác thực thay đổi quyền vai trò");
		assertValidEmailDocument(email.htmlBody());
		assertThat(email.htmlBody()).contains("Quản trị viên", "PROVIDER", "789012", "10", "Xác nhận thay đổi quyền vai trò");
	}

	private static void assertValidEmailDocument(String html) {
		assertThat(html.trim()).startsWith("<!DOCTYPE html>");
		assertThat(html).containsOnlyOnce("<html").containsOnlyOnce("<body").doesNotContain("<th:block");
	}
}
