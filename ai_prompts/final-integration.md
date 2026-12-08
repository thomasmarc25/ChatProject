# Final integration prompt

The user supplied the following task in the Codex chat. Markdown escaping was normalized for readability.

> Hãy tích hợp phần của Trọng trên GitHub vào phần của Phúc trong ChatProject, rồi kiểm tra và hoàn thiện toàn bộ ứng dụng theo đề bài FinalProject.pdf. Hãy trực tiếp sửa mã, chạy kiểm thử và xác minh kết quả trong phiên này.
>
> ## Repository và giới hạn Git
>
> - Repository local nằm tại C:\Users\Legion\Documents\javascript\ChatProject
> - Repository GitHub là https://github.com/thomasmarc25/ChatProject
> - Nhánh tích hợp là nhánh local `Phúc` có dấu, đã tồn tại. Tất cả thay đổi và commit của phiên này phải nằm trên nhánh đó.
> - Tôi cho phép `git fetch origin` để tải mã của Trọng. Tuyệt đối không `git push`, không mở pull request và không thay đổi nhánh hay nội dung trên GitHub. Tôi sẽ tự push và mở PR.
>
> ## 1. Đọc đề và tích hợp mã của hai người
>
> 1. Đọc `AGENTS.md`, `README.md`, tài liệu thiết kế cơ sở dữ liệu, hướng dẫn demo và mã nguồn hiện tại. Tìm và đọc toàn bộ `FinalProject.pdf`, gồm bảng, hình và các trang mô tả yêu cầu. Nếu thiếu file hoặc có nhiều bản đề khác nhau, hãy nêu rõ chỗ đã tìm và hỏi tôi bản cần dùng. Trong lúc chờ, vẫn thực hiện phần tích hợp và kiểm tra các luồng đã có.
> 2. Kiểm tra repo, `origin`, nhánh đang mở và `git status` trước khi sửa. Bảo toàn mọi thay đổi local có sẵn. Nếu thay đổi chưa commit giao với phần sắp merge, hãy làm rõ cách bảo toàn trước khi đụng đến các file đó.
> 3. Chạy `git fetch origin`. Đối chiếu lịch sử và diff giữa `Phúc`, `origin/Phúc` và `origin/main`. Chuyển sang nhánh local `Phúc` nếu cần, rồi chạy `git merge origin/main`. Giữ lịch sử của cả hai người. Không dùng rebase, reset cứng hoặc tạo nhánh thay thế để né conflict.
> 4. Nếu có conflict, đọc và hợp nhất ý đồ của hai bên theo từng chức năng. Kiểm tra cả những xung đột hành vi mà Git có thể tự merge, đặc biệt ở đăng nhập, phiên TCP, online/offline, mở hội thoại, quyền truy cập, chặn người dùng và dữ liệu nhóm. Nối phần xác thực, presence và mở hội thoại của Trọng với các tính năng của Phúc. Rà soát các luồng tạm đã dùng trước đây để ứng dụng sau merge sử dụng nhất quán phiên đăng nhập thật và dữ liệu thật.
>
> ## 2. Đối chiếu từng yêu cầu trong FinalProject.pdf và sửa phần thiếu
>
> - Lập bảng theo từng mã yêu cầu và tiểu mục trong PDF, gồm cả User, Admin và các yêu cầu kỹ thuật. Với mỗi dòng, ghi vị trí trong đề, luồng hoặc điểm vào trong mã, phép thử và trạng thái thực tế.
> - Chỉ đánh dấu đạt khi luồng chạy được từ giao diện hoặc điểm vào chính thức đến server và cơ sở dữ liệu theo đúng yêu cầu. Màn hình có nút nhưng nút chưa hoạt động, dữ liệu giả, đường đi chỉ dành cho demo và tính năng chỉ build được đều phải được đánh giá đúng theo mức độ hoàn thành.
> - Sửa mọi chức năng còn thiếu, hoạt động sai hoặc bị hỏng do merge. Tái sử dụng mã và kiến trúc hiện có. Theo dõi cả các điểm giao nhau giữa hai phần, chẳng hạn thao tác Admin ảnh hưởng đến phiên User, quan hệ chặn ảnh hưởng đến tìm người và nhắn tin, hoặc dữ liệu nhóm phải hiển thị đúng ở cả User và Admin.
> - Giữ khả năng nâng cấp cơ sở dữ liệu hiện có. Nếu cần sửa schema, bổ sung migration bảo toàn dữ liệu và kiểm thử cả khởi tạo mới lẫn nâng cấp. Dùng phiên đã xác thực để xác định người thực hiện và kiểm tra quyền tại server.
>
> ## 3. Chạy kiểm thử toàn hệ thống
>
> - Build và chạy toàn bộ module bằng Java và Maven theo cấu hình của repo. Chạy các bộ kiểm thử có sẵn, bổ sung ca hồi quy khi cần, rồi khởi động Swing, Spring Boot TCP và một PostgreSQL test riêng. Không chạy ca ghi hoặc xóa dữ liệu trên cơ sở dữ liệu đang sử dụng.
> - Dùng ít nhất hai tài khoản User và một tài khoản Admin. Dùng thêm tài khoản ngoài nhóm khi kiểm tra phân quyền. Chạy từng luồng theo bảng đối chiếu PDF, gồm cả trường hợp thành công, dữ liệu sai, thiếu quyền và mở lại ứng dụng để xác nhận dữ liệu còn đúng.
> - Chạy lại các luồng của cả Trọng lẫn Phúc. Chú ý đăng nhập và presence, bạn bè và chặn, chat riêng online/offline, tìm và ẩn lịch sử, LLM, quản lý nhóm, xoay khóa khi thay đổi thành viên và các màn hình Admin theo đề. Với nhóm mã hóa, kiểm tra người ngoài nhóm bị từ chối, người bị xóa không nhận khóa mới và PostgreSQL không lưu bản rõ của tin đã mã hóa.
> - Với chức năng phụ thuộc dịch vụ bên ngoài hoặc khóa API, chạy thử thật khi có cấu hình hợp lệ. Nếu thiếu cấu hình, kiểm tra các nhánh có thể chạy được và ghi rõ ca nào chưa xác minh. Không ghi mật khẩu hoặc khóa API vào mã, commit hay báo cáo.
> - Khi kiểm thử thất bại, tìm nguyên nhân, sửa và chạy lại ca đó cùng các luồng liên quan. Kiểm tra bản cuối sau khi đã hợp nhất tất cả thay đổi.
>
> ## 4. Bàn giao local
>
> - Cập nhật hướng dẫn chạy demo, cấu hình, migration và kết quả kiểm thử theo quy ước của repo. Cập nhật AI usage nếu repo yêu cầu.
> - Sau khi kiểm tra xong, tạo các commit kỹ thuật bằng tiếng Anh trên `Phúc`. Giữ merge commit nếu Git tạo ra và nhóm các bản sửa tiếp theo theo chức năng. Kiểm tra `git diff --check`, `git status` và lịch sử commit cuối. Chỉ commit local.
> - Trả lời cuối bằng tiếng Việt. Nêu mã commit từ `origin/main` đã tích hợp, mã commit local mới, cách xử lý các conflict quan trọng, những chức năng đã bổ sung, bảng đối chiếu theo từng mục PDF, các lệnh thực tế đã chạy, kết quả kiểm thử và những mục chưa thể xác minh cùng lý do cụ thể.

## Follow-up authorization

When asked whether the server should allow an authenticated, active account to send to a non-friend who has not blocked it and is not blocked by it, the user selected **Cho phép nhắn trước khi kết bạn**.
