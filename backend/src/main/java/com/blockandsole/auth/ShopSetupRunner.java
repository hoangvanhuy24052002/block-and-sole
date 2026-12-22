package com.blockandsole.auth;

import com.blockandsole.catalog.StarterCategories;
import com.blockandsole.shared.error.ApiException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Sets up a new shop once, from the server (docs/setup.md): invites the first administrator, adds the standard
 * categories and exits. The running shop sends the email. Prints plain sentences: a person reads them.
 */
@Component
@ConditionalOnProperty(ShopSetupRunner.EMAIL)
public class ShopSetupRunner implements ApplicationRunner {

    static final String EMAIL = "app.setup.admin-email";

    record Input(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 60) String firstName,
                 @NotBlank @Size(max = 60) String lastName) {
    }

    private final FirstAdministratorService administrators;
    private final StarterCategories categories;
    private final Validator validator;
    private final Environment env;
    private final ApplicationContext context;

    ShopSetupRunner(FirstAdministratorService administrators, StarterCategories categories, Validator validator,
                    Environment env, ApplicationContext context) {
        this.administrators = administrators;
        this.categories = categories;
        this.validator = validator;
        this.env = env;
        this.context = context;
    }

    /** For the set-up command: no web port, no background jobs, quiet logs. Other starts are unchanged. */
    public static String[] arguments(String[] args) {
        if (Arrays.stream(args).noneMatch(a -> a.startsWith("--" + EMAIL))) {
            return args;
        }
        List<String> all = new ArrayList<>(List.of(args));
        all.addAll(List.of("--server.port=-1", "--app.jobs.enabled=false", "--app.mail.poller-enabled=false",
                "--logging.level.root=WARN", "--spring.main.banner-mode=off"));
        return all.toArray(String[]::new);
    }

    @Override
    public void run(ApplicationArguments args) {
        int code = setUp(new Input(env.getProperty(EMAIL), env.getProperty("app.setup.admin-first-name"),
                env.getProperty("app.setup.admin-last-name")));
        System.exit(SpringApplication.exit(context, () -> code));
    }

    int setUp(Input in) {
        Set<ConstraintViolation<Input>> wrong = validator.validate(in);
        if (!wrong.isEmpty()) {
            System.err.println("Nothing was changed. Give --app.setup.admin-email, --app.setup.admin-first-name and "
                    + "--app.setup.admin-last-name. To fix: "
                    + String.join(", ", wrong.stream().map(v -> v.getPropertyPath() + " " + v.getMessage()).sorted().toList()));
            return 1;
        }
        try {
            administrators.invite(in.email(), in.firstName(), in.lastName());
        } catch (ApiException e) {
            System.err.println("Nothing was changed. " + e.getMessage());
            return 1;
        }
        int added = categories.addMissing();
        System.out.println("Done. An invitation is on its way to the address you gave (the running shop sends it; the "
                + "link works for 7 days). Categories added: " + added + ".");
        return 0;
    }
}
