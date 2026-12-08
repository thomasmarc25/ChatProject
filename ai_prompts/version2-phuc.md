# Version 2 task prompt

The assignment below was observed in the current Codex chat.

~~~~text
Hãy triển khai đầy đủ các nhiệm vụ được giao cho Phúc trong đồ án ChatProject phiên bản 2. Hãy sửa mã nguồn, chạy kiểm thử và xác minh kết quả trước khi kết thúc.\
\
Repository local: C:\Users\Legion\Documents\javascript\ChatProject\
Nhánh làm việc: nhánh local \`Phúc\` có dấu, đã tồn tại.\
\
\## 1. Chuẩn bị và phạm vi\
\
\- Đọc AGENTS.md, README, thiết kế cơ sở dữ liệu và mã nguồn hiện tại. Kiểm tra git status và nhánh đang mở, sau đó dùng trực tiếp nhánh local \`Phúc\`. Mọi thay đổi và commit của nhiệm vụ này phải nằm trên nhánh đó. Giới hạn thao tác Git ở local. Tôi sẽ tự push và mở pull request.\
\- Fetch \`origin\` để biết trạng thái mới nhất của \`main\` và \`Phúc\`. Đối chiếu trước khi sửa vì phần của thành viên khác có thể đã thay đổi. Giữ các thay đổi local có sẵn và lịch sử của nhóm. Nếu cần đồng bộ để dùng phần phụ thuộc đã được merge, tích hợp vào \`Phúc\` theo cách giữ lịch sử.\
\- Phạm vi của Phúc gồm User 6–9, User 11d–h và User 12a–g. Các mục User 1–5, User 11a–c, User 10 và Admin 1–9 thuộc Trọng. Tái sử dụng phần của Trọng qua giao diện hiện có hoặc thay đổi tích hợp tối thiểu tại chỗ hai phần giao nhau.\
\- Theo kiến trúc hiện tại của repo. Swing gửi yêu cầu TCP JSON đến Spring Boot. Server xử lý nghiệp vụ và truy cập PostgreSQL. Dùng schema, lớp và quy ước phản hồi có sẵn. Với thay đổi schema thật sự cần thiết, cung cấp cách cập nhật cơ sở dữ liệu hiện có mà vẫn giữ dữ liệu.\
\- Lấy danh tính người thực hiện từ phiên đã được server xác thực. Nếu phần đăng nhập, online/offline hoặc mở hội thoại của Trọng chưa có, hãy kiểm tra hợp đồng tích hợp, hoàn thành phần nghiệp vụ độc lập có thể kiểm thử và chỉ rõ phần chưa thể xác minh xuyên suốt. Trạng thái online phải đến từ nguồn thực tế khi chạy tích hợp.\
\
\## 2. User 6–9 — Bạn bè, lời mời và tìm người\
\
\### Server và cơ sở dữ liệu\
\
\- Chuyển các luồng JDBC hiện chạy trực tiếp trong Swing sang server TCP. Giữ hành vi W08 là xem, lọc, đồng ý và từ chối lời mời đến. Giữ hành vi W09 là xác nhận hủy kết bạn, xóa đúng quan hệ và cập nhật danh sách.\
\- Đọc danh sách bạn bè thật và hỗ trợ lọc theo tên hoặc tên đăng nhập. Lấy trạng thái online/offline từ phần presence của Trọng. Có cách xem riêng bạn bè đang online theo mục 8.\
\- Tìm người dùng theo tên đăng nhập hoặc họ tên từ PostgreSQL. Áp dụng quy tắc chặn của dự án để tài khoản bị chặn không xuất hiện trong kết quả tương ứng.\
\- Cho phép gửi lời mời mới. Kiểm tra tài khoản đích hợp lệ, tự gửi, đã là bạn, lời mời đang chờ ở cả hai chiều và quan hệ chặn. Xử lý trường hợp hai người gửi gần như đồng thời.\
\- Khi đồng ý, đổi trạng thái lời mời và tạo quan hệ bạn bè trong cùng giao dịch. Khi từ chối, chỉ lưu kết quả từ chối. Khi hủy kết bạn, xóa đúng cặp quan hệ và giữ lịch sử lời mời.\
\- Khi chặn, lưu quan hệ chặn, hủy kết bạn nếu đang là bạn và xử lý lời mời đang chờ theo thiết kế dự án trong cùng giao dịch. Sau đó áp dụng chặn vào tìm người, gửi lời mời và điều kiện nhắn tin.\
\
\### Giao diện Swing\
\
\- Nối các thao tác với các màn hình Bạn bè, Yêu cầu kết bạn và Tìm người. Chạy yêu cầu mạng ngoài luồng giao diện, cập nhật đúng dòng sau khi lọc hoặc sắp xếp, hiển thị kết quả và cho phép tải lại khi lỗi.\
\- Từ danh sách bạn bè online hoặc kết quả tìm người, chuyển đúng tài khoản sang luồng mở chat và tạo nhóm. Dùng luồng mở hội thoại của Trọng cho trường hợp chưa có hội thoại, và dùng chức năng tạo nhóm ở mục 12 để điền sẵn người dùng được chọn.\
\- Kiểm thử ít nhất luồng A gửi lời mời cho B, B đồng ý, hai bên thấy quan hệ, A hủy, rồi mở lại ứng dụng để xác nhận. Kiểm tra riêng từ chối, gửi trùng và chặn.\
\
\## 3. User 11d–h — Xóa, tìm lịch sử và hỗ trợ soạn tin bằng LLM\
\
\- \*\*11d–e:\*\* Cài đặt xóa toàn bộ lịch sử hoặc xóa một hay nhiều tin đã chọn theo phạm vi từng người dùng. Dùng cơ chế ẩn tin theo người xem trong thiết kế hiện tại. Kiểm tra ở server rằng người yêu cầu có quyền xem các tin đó. Sau khi xóa, tải lại hoặc mở lại ứng dụng vẫn giữ kết quả, còn người bên kia vẫn xem được tin. Thao tác xóa toàn bộ phải áp dụng cho lịch sử trong cơ sở dữ liệu, bao gồm các tin chưa hiển thị trên màn hình.\
\- \*\*11f:\*\* Tìm theo chuỗi trong lịch sử với một người bằng dữ liệu thật. Khi bấm kết quả, mở đúng ngữ cảnh, cuộn tới tin và đánh dấu theo ID. Kiểm tra với hai tin có nội dung giống nhau.\
\- \*\*11g:\*\* Tìm xuyên suốt lịch sử chat riêng của tài khoản trên server, bao gồm hội thoại chưa từng mở trong phiên. Áp dụng quyền xem và trạng thái ẩn tin. Từ kết quả, mở đúng hội thoại và đến đúng tin. Kiểm tra việc tải lại lịch sử sau khi mở hội thoại vẫn giữ được vị trí kết quả.\
\- \*\*11h:\*\* Nối nút gợi ý hoặc chỉnh nội dung với một LLM thật. Gọi nhà cung cấp từ server và đọc cấu hình, khóa API từ môi trường. Gửi phần nội dung người dùng chọn, xử lý trạng thái đang tải, timeout và lỗi. Cho phép xem, sửa hoặc đưa gợi ý về ô soạn trước khi người dùng chủ động gửi. Kiểm thử luồng lỗi và xác minh cuộc gọi thật khi có cấu hình hợp lệ.\
\
\## 4. User 12a–g — Nhóm chat\
\
\- \*\*12a–c:\*\* Tạo nhóm có ít nhất một người khác bằng tên đăng nhập hợp lệ. Lưu nhóm, người tạo và danh sách thành viên. Nối thao tác đổi tên và thêm thành viên với server. Kiểm tra tài khoản hợp lệ, thành viên trùng và trạng thái thành viên.\
\- \*\*12d–e:\*\* Gán quyền admin nhóm và xóa thành viên. Kiểm tra quyền tại server theo vai trò trong nhóm. Chỉ admin nhóm được xóa thành viên theo đề. Giữ các quy tắc trong thiết kế dữ liệu về thành viên rời nhóm và việc nhóm còn admin.\
\- \*\*12f:\*\* Gửi, nhận và tải lại lịch sử tin nhóm bằng dữ liệu thật. Kiểm tra tư cách thành viên trước khi gửi hoặc đọc. Kiểm thử với hai thành viên và một tài khoản ngoài nhóm. Dữ liệu nhóm, thành viên và vai trò phải lưu theo schema chung để màn hình Admin 3 của Trọng có thể dùng.\
\- \*\*12g:\*\* Triển khai mã hóa nhóm theo thiết kế đã thống nhất trong repo. Rà soát các bảng khóa công khai, phiên bản khóa nhóm và gói khóa thành viên trước khi bổ sung gì mới. Dùng thư viện hoặc API mật mã chuẩn. Với nhóm mã hóa đầu cuối, client mã hóa và giải mã, còn server lưu bản mã và phân phối gói khóa theo quyền. Kiểm tra vòng đời khóa khi bật mã hóa hoặc thay đổi thành viên, đặc biệt việc thành viên bị xóa không nhận khóa dùng cho tin mới. Kiểm thử rằng hai thành viên hợp lệ đọc được tin, tài khoản ngoài nhóm không đọc được và cơ sở dữ liệu không chứa bản rõ của tin nhóm mã hóa.\
\
\## 5. Kiểm thử và bàn giao\
\
\- Build các module bị ảnh hưởng bằng Java và Maven theo cấu hình repo. Chạy kiểm thử xuyên suốt với Swing, Spring Boot TCP và một PostgreSQL test riêng. Dùng ít nhất hai tài khoản để xác minh quyền và kết quả sau khi mở lại ứng dụng.\
\- Chạy lại các luồng đã có là xử lý lời mời đến, hủy kết bạn và nhắn tin riêng ngoại tuyến. Kiểm tra các nút mới đang đi qua luồng thật, các thao tác bất hợp lệ bị server từ chối và dữ liệu không bị ghi trùng khi thử lại.\
\- Cập nhật hướng dẫn cấu hình và chạy demo, gồm PostgreSQL, TCP, các tài khoản thử và biến môi trường LLM. Ghi AI usage và kết quả kiểm thử thực tế theo hướng dẫn repo. Nếu một kiểm thử cần cấu hình bên ngoài hoặc phần tích hợp của Trọng, ghi rõ điều kiện còn thiếu.\
\- Khi mã và kiểm thử đã ổn, tạo một vài commit kỹ thuật có nội dung tiếng Anh trên \`Phúc\`. Ưu tiên ba nhóm: bạn bè và tìm người, lịch sử và LLM, nhóm chat và mã hóa.\
\- Trả lời cuối bằng tiếng Việt. Đối chiếu từng mục 6a–d, 7a–b, 8, 9, 11d–h và 12a–g với trạng thái thực tế. Nêu những luồng đã chạy, lệnh đã dùng, kết quả, mã commit và phần còn phụ thuộc vào công việc của Trọng.
~~~~
