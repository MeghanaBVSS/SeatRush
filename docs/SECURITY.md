# Security review

Reviewed for version 2.0. [Architecture](ARCHITECTURE.md#security) lists the risks and measures. This page records what was checked, what was changed and what remains.

## Checked by tests

| Question | How |
|---|---|
| Is any endpoint open by accident? | `SecurityIT` reads the endpoint list from the running application and calls each one without a sign-in. Only a short, explicit list may answer |
| Can a customer reach an administrator endpoint? | The same test calls every `/api/admin` endpoint as a customer and expects 403 |
| Can one customer see or change another's purchase? | Reservations, payments, bookings, tickets, PDFs and transfers all answer 404 to a stranger |
| Can a token be forged? | No signature, wrong key, wrong algorithm, expired, made for another purpose, and claims swapped under a valid signature are all refused |
| Can one account flood the server? | More than 240 changes a minute answer 429. Accounts are counted, not addresses, because a whole office can share one address |
| Can a ticket be copied, guessed or used twice? | `TicketIT`: signed codes, replaced codes, and two scanners at the same moment |
| Can staff of one venue scan for another? | `TicketIT` |
| Can a payment message be forged or repeated? | `PaymentIT` |

## Checked on every push and every week

- **CodeQL** with the extended security queries, for Java, TypeScript and the workflows
- **Trivy** for fixable high and critical findings in both images, every library and the Terraform configuration. It is pinned by digest, because several of its tags were [replaced with malicious ones in 2026](https://github.com/aquasecurity/trivy/security/advisories/GHSA-69fq-xp46-6x23)
- **npm audit**, **gitleaks** over the whole history, and **Dependabot** once a week

## Changed in this review

- A limit on changes per account, and early refusal when the server is full
- Arithmetic on numbers from a request in the Engineering Lab can no longer overflow (found by CodeQL)
- AWS containers may only connect outwards over HTTPS
- `lz4-java` and `snappy-java` raised above the versions Kafka's client asks for, and system packages updated when images are built

## Accepted, and why

- **Access tokens cannot be revoked.** They live 15 minutes. Removing an administrator's role takes effect after that. Door staff are checked in the database, so for them it is immediate.
- **Somebody with many addresses can try many passwords for one account.** Locking the account itself would let anybody lock out anybody. A second factor would be the right answer.
- **A ticket's QR link shows the event, seat and status to whoever has it.** That is what a paper ticket does. It never shows the name of the holder.
- **The Engineering Lab creates load.** It is off by default, off in the AWS configuration, and refuses to run with a real payment provider.
- **CSRF protection is switched off in Spring Security.** The API reads a bearer header, which a browser never sends by itself. The refresh cookie is SameSite=Strict and its endpoint needs a custom header as well. CodeQL reports this, and `.github/codeql.yml` records the exception.
- **Four third-party GitHub Actions are used by version tag, not by commit.** CodeQL rates this as medium. The workflows can only read the repository and hold no secrets.
- **No external penetration test** has been done.
