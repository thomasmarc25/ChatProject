# ChatProject

ChatProject is the Java Application Programming final project. The User and Admin
desktops use Swing and connect to a Spring Boot TCP server. PostgreSQL is the
shared source for accounts, social relationships, chat, groups and administrative reports.

- [Run the packaged application and demo](docs/version2-user-guide.md)
- [Admin workflows](docs/admin-run-guide.md)
- [Database design](docs/database-design.md) and [SQL setup and upgrade](script/README.md)
- [Final Project requirement matrix and verification](docs/final-project-verification.md)
- [AI usage](AI-LOG.md)

## Build

Use JDK 21 and Maven from the repository root.

```powershell
.\script\build-release.ps1
```

The `release` directory contains `chat-user.jar`, `chat-admin.jar`,
`chat-server.jar` and a shared properties file. See the demo guide for the
database setup and all three launch commands.

`src/chat-user` contains the User desktop, `src/chat-admin` contains the Admin
desktop, and `src/chat-server` contains the TCP server and PostgreSQL access.
The Version 1 UI and database submission records remain in
[the Version 1 checklist](docs/version1-submission-checklist.md) and [its report](report.docx).
