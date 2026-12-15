# EarBudsGlobal

Ứng dụng miuix và mô-đun HyperOS phát triển từ Dali Buds 8 Lite 0.37.

Ghép nối và kết nối tai nghe trong Bluetooth, mở EarBuds Global, cấp quyền Thiết bị ở gần rồi xác minh tai nghe. Sau khi lưu, đóng/mở hộp để tạo phiên mới. Bật ba phạm vi của mô-đun trong LSPosed để dùng tích hợp HyperOS.

Debug APK được build từ GitHub Actions. Build cục bộ với JDK 17, Gradle 9.6.0, Android SDK 37.2 và `gradle :app:assembleDebug`. Chữ ký debug GitHub khác bản 0.37 thử nghiệm.

## 0.43 debug

Ảnh hộp mở của REDMI Buds 8 Lite được trích từ vùng ảnh thiết bị trong
Cài đặt Xiaomi do người dùng cung cấp. APK chỉ chứa vùng ảnh hộp và tai nghe.
Cài đặt hiển thị khi kết nối chọn Popup, HyperIsland, cả hai, Tắt hoặc Thông minh.
Chế độ Thông minh dùng popup khi nhận diện được launcher đang mở. Khi không
đọc được ứng dụng trên cùng, mô-đun chọn đường HyperIsland của Xiaomi.

## 0.40 debug

Trang chủ dùng thẻ trạng thái và thẻ thiết bị có ảnh REDMI Buds 8 Lite.
Thanh tab, tiêu đề và hộp thoại xác nhận dùng Miuix Glass 0.9.5-rc06,
cùng bộ Miuix Symbols. Hình sản phẩm lấy từ [Xiaomi Global](https://www.mi.com/global/product/redmi-buds-8-lite/).

## 0.39 debug

Trang chủ hiển thị phản hồi của mô-đun và các phiên tai nghe. Cài đặt có công tắc
popup kết nối, thông báo pin Focus và giữ pin hộp theo phiên. Nút nạp lại phạm vi
đòi quyền root từ trình quản lý của máy và yêu cầu người dùng chọn phạm vi.
Bluetooth Xiaomi được nạp lại bằng cách dừng đúng hai tiến trình của gói;
MiLink và Cài đặt được hệ thống mở lại khi dùng trang tương ứng.

## Lịch sử Dali Buds

# Dali Buds 8 Lite Settings

Bản thử nghiệm dành cho Dali HyperOS 4. LSPosed với libxposed API 102 chèn hai mục vào trang chi tiết tai nghe trong Cài đặt Bluetooth. Chọn phạm vi Cài đặt (com.android.settings) và Bluetooth Xiaomi (com.xiaomi.bluetooth) trong LSPosed để thử cả trang điều khiển và popup. Kết nối REDMI Buds 8 Lite và mở trang chi tiết. Mô-đun xác minh VID/PID qua Bluetooth trước khi hiện điều khiển và hỗ trợ cả tai nghe đã đổi tên. Dùng ba nút chế độ nghe trực tiếp trên trang chi tiết. Bộ chỉnh âm mở hộp thoại MIUIX từ cùng trang. Nếu thao tác không kết nối được, thoát hẳn Xiaomi Earbuds rồi thử lại.

Bản 0.10 mở thẳng trang điều khiển Xiaomi khi chạm Buds 8 Lite Global 01013A01 đã ghép nối trong danh sách Bluetooth. Thao tác vào chi tiết thiết bị cũng mở cùng trang Xiaomi. Mô-đun gọi activity nạp split có sẵn trong Cài đặt và truyền đối tượng BluetoothDevice thật. Khi Cài đặt thiếu mã model, bản test chỉ dùng thiết bị đã ghi nhận 01013A01 trong log của chủ máy. Với đúng model này, bản test bật cờ ANC ở vị trí 16 trong chuỗi 24 ký tự mà MiuiHeadsetFragment 1.85 đọc. Các cờ khác lấy theo Cài đặt nếu có chuỗi hợp lệ. Sau khi mở, plugin Xiaomi tự truy vấn trạng thái và gửi các lệnh điều khiển. Các điều khiển BudsLink vẫn có sẵn trong trang chi tiết và không mở kết nối kiểm tra khi trang đã nhận diện đúng model Xiaomi.

Bản 0.11 giữ đường mở của 0.10 và thử popup gốc trong thời gian ngắn sau sự kiện kết nối profile tai nghe đã xác nhận cho 01013A01. Sửa điều kiện “đã kết nối” của Fast Connect V1/V2 cho đúng tai nghe thử nghiệm. Phần hiển thị vẫn lấy dữ liệu quảng bá và pin từ Xiaomi, và còn phụ thuộc điều kiện gốc như mở khóa, khoảng cách và tài nguyên. Không thêm bất kỳ ID mẫu Pro nào vào phạm vi sửa. Dò log bằng tag DaliBudsPopup.

Bản 0.12 dùng mã gói io.github.dalibuds.reconnect để Vector đăng ký như một mô-đun mới. Tắt mô-đun cũ trong Vector trước khi bật Dali Buds Fast Connect Test và chọn cả hai phạm vi. Bản này ghi log lúc libxposed nạp qua trình ghi log của Vector. Sau khi dịch vụ Fast Connect khởi tạo thành công, nó ghi phiên bản và PID vào files/dali-buds-popup-0.12.txt trong vùng device-encrypted của Bluetooth Xiaomi.

Phần giao thức và cấu hình thiết bị được port từ BudsLink. Mã xác thực tham chiếu redmiBudsAuthenticator.js. Mã khung, thiết lập và xác minh model tham chiếu redmiBudsSocket.js, redmiBudsConfig.js và deviceConfigs/RedmiBuds8Lite.js. BudsLink ghi công myemirhan cho cấu hình Buds 8 Lite và dẫn Gadgetbridge cùng android_packages_apps_XiaomiTWS cho phần giao thức.

- https://github.com/maniacx/BudsLink/tree/main/src/lib/devices/redmiBuds
- https://maniacx.github.io/BudsLink/redmi
- https://codeberg.org/Freeyourgadget/Gadgetbridge
- https://github.com/web1n/android_packages_apps_XiaomiTWS

Giấy phép GPL-3.0, xem LICENSE. Dựng APK trên Linux x86_64 bằng JDK 17 trở lên, Python 3, curl, zip và unzip. Chạy ./prepare-tools.sh rồi ./build.sh. Khóa test được tạo cục bộ khi build.

tests/budslink-auth-vectors.txt chứa kết quả từ triển khai JavaScript tham chiếu. ProtocolCheck kiểm tra các vector đó và bố cục khung gửi.

Bản 0.13 ghi dấu kiểm tra theo PID ngay khi ứng dụng Bluetooth Xiaomi khởi tạo, khi Android gắn dịch vụ Fast Connect, khi cài hook và khi dịch vụ hoàn thành onCreate. Dấu kiểm tra nằm ở /data/user_de/0/com.xiaomi.bluetooth/files/dali-buds-popup-0.13.txt. Mô-đun vẫn giữ cùng mã gói với 0.12 để cài đè.

Bản 0.14 theo dõi SplitDexClassLoader của Qigsaw trong tiến trình Bluetooth Xiaomi để cài hook trên đúng lớp MiuiFastConnectService được nạp. Dấu kiểm tra theo PID và lỗi tìm lớp hoặc cài hook nằm ở /data/user_de/0/com.xiaomi.bluetooth/files/dali-buds-popup-0.14.txt.

Bản 0.15 mở cửa sổ kiểm tra từ sự kiện A2DP hoặc HFP đầu tiên của tai nghe đã ghép nối. File /data/user_de/0/com.xiaomi.bluetooth/files/dali-buds-popup-0.15.txt ghi trạng thái hai profile, sự hiện diện của hồ sơ reconnect gốc, danh sách loại trừ theo ID, quảng bá V1/V2 qua bộ kiểm tra gốc và kết quả gọi popup. Tính năng điều khiển trong Cài đặt giữ đường mở trực tiếp.

Bản 0.16 nghe độc lập các sự kiện kết nối ACL, A2DP và HFP của Android. Trên Dali, mô-đun theo dõi thêm thông báo kết nối của Fast Connect và yêu cầu lượt quét BLE gốc cho Buds 8 Lite đã ghép nối nếu màn hình đã mở khóa và popup chưa được hiện. Fast Connect vẫn kiểm tra quảng bá gốc rồi quyết định hiển thị. File /data/user_de/0/com.xiaomi.bluetooth/files/dali-buds-popup-0.16.txt ghi đường sự kiện đã vào, trạng thái quét và các bước kiểm tra popup.

Bản 0.17 yêu cầu quét BLE trực tiếp từ sự kiện ACL kết nối của Buds đã ghép nối. A2DP và HFP có thể thử lại trong cùng cửa sổ nếu Fast Connect chưa sẵn sàng. Mô-đun dùng phiên bản dịch vụ đang chạy, gửi yêu cầu vào handler gốc và ghi các điều kiện quét vào dali-buds-popup-0.17.txt. Không cần thông báo kết nối Xiaomi đến trước khi yêu cầu quét.

Bản 0.18 khởi động component dịch vụ Fast Connect khai báo trong APK Xiaomi nếu lớp đã nạp nhưng dịch vụ chưa chạy khi Buds kết nối lại. Áp dụng cho tai nghe thử nghiệm đã ghép nối, khi Bluetooth bật và màn hình mở khóa. Mô-đun giữ nguyên thuộc tính vô hiệu hóa Fast Connect của hệ thống, thử lấy handler trong 2,5 giây đầu và ghi kết quả khởi động vào dali-buds-popup-0.18.txt.

Bản 0.19 ghi riêng việc tìm thấy quảng bá mang ID thật của Buds, kết quả kiểm tra quảng bá do Xiaomi thực hiện, và sự hiện diện của hồ sơ AT reconnect sau thông báo kết nối. Các mốc nằm trong dali-buds-popup-0.19.txt.

Bản 0.20 thử thông báo pin kết nối của Xiaomi trên thanh trạng thái khi Buds không có hồ sơ AT reconnect. Mô-đun dùng pin hai tai Xiaomi báo cho thiết bị đã ghép nối và chỉ nới kiểm tra tương thích của thông báo cho đúng Buds 8 Lite trong lần kết nối lại. Đây là thông báo trên thanh trạng thái. Popup Fast Connect cỡ lớn vẫn đi theo đường quảng bá đã có.

Bản 0.21 dùng đường Fast Connect của 0.19 và thử đọc pin trực tiếp khi nhận kết nối ACL hoặc profile của Buds 8 Lite đã ghép nối. Yêu cầu Get Device Info dùng giao thức BudsLink, xác thực mã thiết bị trước khi đọc số pin và kết thúc sau tối đa sáu giây. Log dali-buds-popup-0.21.txt ghi số pin, cờ sạc và thời gian sau khi thiết bị phát sự kiện kết nối. Để kiểm tra lúc tai còn trong hộp, mở nắp và giữ nguyên ít nhất tám giây.

Bản 0.22 dùng số pin đã xác thực từ Buds 8 Lite Global 01013A01 để thử hiển thị cửa sổ Fast Connect của Xiaomi. Yêu cầu cục bộ được chuyển một lần giữa tiến trình Bluetooth và Bluetooth :ui qua tệp riêng của ứng dụng. Cửa sổ yêu cầu thiết bị đã ghép nối, màn hình mở khóa và đủ ba số pin. Phiên hiển thị không đăng ký callback ghép nối với dịch vụ Xiaomi, không đổi ID model và không phát gói quảng bá BLE. Cách tách phiên hiển thị khỏi phiên ghép nối được đối chiếu với mã công khai HyperEars (silverpoetry/HyperEars).

Bản 0.23 giữ lần đọc pin sớm khi ACL kết nối. Nếu tai nghe đóng RFCOMM hoặc trả thiếu pin, mô-đun đợi A2DP/HFP báo đã kết nối rồi thử lại có giới hạn, tối đa ba lượt trong một lần mở nắp. Mỗi lượt dùng socket riêng, đóng socket trước khi chuyển pin cho popup. Log dali-buds-popup-0.23.txt ghi số lượt đọc và kết quả.

Bản 0.24 thêm chuyển động trượt lên 320 ms cho popup Xiaomi sau khi đã dựng xong giao diện. Nếu Xiaomi đã nạp hoạt ảnh nhiều khung hình cho model thì phát lại khi cửa sổ chuẩn bị vẽ. Với hình tĩnh, ảnh tai nghe và hộp hiện dần. Mô-đun tuân theo cài đặt tắt hiệu ứng của Android.

Bản 0.25 chuyển nút Cài đặt trên popup sang trang tai nghe của Cài đặt Bluetooth. Trong cửa sổ kết nối lại của Buds đã ghép nối, ghi giá trị pin mà HyperIsland nhận và bù pin tai phải từ lần đọc trực tiếp nếu Xiaomi chuyển giá trị thiếu hoặc ngoài khoảng phần trăm. Phần bù chỉ dùng dữ liệu vừa đọc trong cùng lần mở nắp.

## 0.26 test

- The Xiaomi Bluetooth host publishes one Focus V3 detail notification for the verified Buds 8 Lite. The payload and notification channel follow OppoPods' host publication; the module keeps the existing native reconnect popup and uses confirmed battery readings.
- MiLink hooks the headset admission, battery and ANC runtime interfaces used by HyperEars. The native card owns volume and audio routing. MiLink reads the connected snapshot from a caller-restricted provider, and the Bluetooth process performs ANC commands with immutable, device-specific actions.
- Enable `com.milink.service` in the module scope in addition to Xiaomi Bluetooth and Settings. Log tags are `DaliBudsSurfaces` and `DaliBudsPopup`. The exact runtime class and method availability depends on the installed MiLink version.

References: [OppoPods](https://github.com/1812z/OppoPods), [HyperEars](https://github.com/silverpoetry/HyperEars), [HyperNotification Focus V3](https://github.com/xzakota/HyperNotification).

## 0.27 test

Thẻ Focus khai báo hai nút trong hàng nút của mẫu Focus V3. Bỏ khai báo nút ở tầng thông báo Android để trình render không chèn thêm nút vào cạnh tiêu đề. Rút gọn dòng pin trái, phải và hộp để dùng chiều rộng của thẻ.

## 0.28 test

MiLink 18.2.0.12 on Dali uses a generic image lookup in `HeadSetsDetail.a0`. This test supplies model-specific artwork from the existing Fast Connect cache to the native card's `device_item` and reduces that image slot to 104 dp. If the cache contains only the model's case artwork, the card uses that image. Other MiLink versions keep the stock presentation.

## 0.29 test

MiLink uses the stock Xiaomi card and stock headset asset. For MiLink 18.2.0.12, an open card requests a new battery reading every five seconds. Only fresh, valid components are merged at the stock card's battery renderer. If a component is missing or the reading expires, the renderer uses the native value. There is no periodic read while the card is closed. Focus retains its existing path.

## 0.30 test

The MiLink bridge ports the TWS carrier, SDK ANC commands, property refresh and separate ANC-change event from HyperEars. The compatibility carrier is used only inside MiLink. Buds protocol validation and other surfaces still use the actual model. Dali MiLink 18's native card returns success only after the earbuds confirm the selected mode. The card remains owned and rendered by MiLink.

Upstream GPL-3.0 code adapted into Java: [MiLinkServiceHook](https://github.com/silverpoetry/HyperEars/blob/main/system-module/src/main/java/dev/hyperears/hook/MiLinkServiceHook.kt), [MiLinkCarrierIdentity](https://github.com/silverpoetry/HyperEars/blob/main/system-module/src/main/java/dev/hyperears/hook/MiLinkCarrierIdentity.kt), and [MiLinkStateCodec](https://github.com/silverpoetry/HyperEars/blob/main/integration/src/main/java/dev/hyperears/integration/MiLinkStateCodec.kt).

## 0.31 test

Restores the native MiLink battery getter hooks and preserves the most recent confirmed case percentage for the current connection when case telemetry disappears, following HyperEars's `EarbudState.batteryForDisplay`. Last-known values do not carry a charging flag. Focus uses an open-lid white REDMI Buds 8 Lite product photo cropped for the notification icon. The photo is from Xiaomi Global and remains Xiaomi's artwork. [Product page](https://www.mi.com/global/product/redmi-buds-8-lite/) · [Image source](https://i02.appmifile.com/mi-com-product/fly-birds/redmi-buds-8-lite/pc/white.png).

## 0.32 test

Focus returns to the existing model icon from Xiaomi Fast Connect. Settings renders a retained case percentage only when its native case reading is unavailable. The Settings process receives only the percentage for the matching connected MAC through a separate provider operation.

MiLink uses the native runtime ANC command path from the HyperEars port, including the ANC property event and SDK callbacks. Dali's native card conversion remains in the display getter.

## 0.33 test

The MiLink card launches the exported Xiaomi Bluetooth settings entry directly on the user click, with the actual Buds device and its model ID. Launching no longer depends on the Focus notification's PendingIntent or on cached battery data. The Dali click path includes a fallback when its headset controller has not attached.

## 0.34 test

Tapping the Focus card body opens a private quick-control activity scoped to the paired Buds 8 Lite connection that published the card. The panel shows three live battery readings, last-known case percentage when available, three ANC selections and a link to the native Xiaomi headset Bluetooth screen. The selected ANC mode follows the earbud's confirmed result. The two direct Focus actions remain available.

## 0.35 test

The Focus panel includes an Android Views port of PuddingPods' popup layout,
`PodStatus` and the three-mode part of `AncSwitch`, with upstream day/night
battery PNGs and ANC vector drawables. The popup uses the Buds 8 Lite device
session and verified three-mode control. Pudding-only tabs and transport are
outside this port.

Upstream project: [C1-000/PuddingPods](https://github.com/C1-000/PuddingPods/tree/0caa907dfd0f0203f4b92d2d5a1cedc549f6d1ad)
(GPL-3.0, see upstream README; adapted Java code in `PuddingPopupContent.java`).

## 0.36 test

Places Focus popup status below the device title. The three battery columns
now share equal widths and use their own symmetric padding, so both divider
lines have matching insets on either side in portrait and landscape.

## 0.37 test

Uses the adapter and address-keyed session structure from [HyperEars](https://github.com/silverpoetry/HyperEars).
`EarbudAdapters` selects the verified model. `BudsSession` implements its BudsLink
RFCOMM protocol. Android and Xiaomi callbacks route by bonded address, and Focus
and MiLink consume separate snapshots for each connection. This build still
registers the verified REDMI Buds 8 Lite pairing. The Xiaomi popup keeps its
existing Buds 8 Lite model ID and artwork.

## Tích hợp đa hãng HyperEars

Mã HyperEars được ghim tại `c5737a6313f6729c001898aa8a4f1a5b675e01aa` trong
`vendor/HyperEars`. Khi phát triển cục bộ, chạy `git submodule update --init`.
`protocol`, `integration` và runtime dùng GPL-3.0-only của HyperEars.
Các thay đổi riêng của EarBudsGlobal nằm trong `tools/prepare-hyperears.py`.

Trên Android 15 trở lên, tai nghe đa hãng đang kết nối xuất hiện ngay trong **Trang chủ**
của EarBudsGlobal. Danh sách và công tắc adapter nằm trong **Cài đặt → Hãng và mẫu hỗ trợ**. Bật các scope Bluetooth Android, Bluetooth Xiaomi
và MiLink trong LSPosed, rồi dùng mục **Nạp lại** để khởi động lại các tiến trình tương ứng.
REDMI Buds 8 Lite đã xác minh trong EarBudsGlobal có mục riêng trong registry và vẫn dùng
driver BudsLink của EarBudsGlobal. Các tai nghe khác dùng runtime HyperEars theo khả năng
adapter và dữ liệu xác nhận từ thiết bị.
